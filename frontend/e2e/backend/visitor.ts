import {
  type Browser,
  type BrowserContext,
  type BrowserContextOptions,
  expect,
  type Page,
} from '@playwright/test';

import { chooseAccount } from '../support/pages';

export const API = '/api/v1';

type Account = { id: string; customerName: string; accountType: string };

/** A real visitor: a browser of its own with its own cookies, which gets a real workspace. */
export class Visitor {
  readonly context: BrowserContext;
  readonly page: Page;

  private constructor(context: BrowserContext, page: Page) {
    this.context = context;
    this.page = page;
  }

  static async launch(browser: Browser, options?: BrowserContextOptions): Promise<Visitor> {
    const context = await browser.newContext(options);
    const page = await context.newPage();
    await page.goto('/');
    await page.getByRole('button', { name: 'Launch Interactive Demo' }).click();
    await expect(page.getByRole('heading', { name: 'Preparing your sandbox' })).toBeVisible();
    const visitor = new Visitor(context, page);
    await visitor.seesDashboard();
    return visitor;
  }

  seesDashboard() {
    return expect(this.page.getByRole('heading', { level: 1, name: 'Overview' })).toBeVisible({
      timeout: 60_000,
    });
  }

  /** Uses the cookie of this browser, but not the application. */
  get(path: string) {
    return this.context.request.get(`${API}${path}`);
  }

  async read<T>(path: string): Promise<T> {
    const response = await this.get(path);
    expect(response.status(), path).toBe(200);
    return (await response.json()) as T;
  }

  async post(path: string, key: string, data: unknown) {
    const { csrfToken, generation } = await this.read<{ csrfToken: string; generation: number }>(
      '/demo/sessions/current',
    );
    return this.context.request.post(`${API}${path}`, {
      data,
      headers: {
        'Idempotency-Key': key,
        'X-CSRF-Token': csrfToken,
        'X-Workspace-Generation': String(generation),
      },
    });
  }

  async accounts() {
    return (await this.read<{ content: Account[] }>('/accounts?size=50')).content;
  }

  /** In cents, by account. */
  async balances() {
    const query = (await this.accounts()).map(({ id }) => `accountId=${id}`).join('&');
    const balances = await this.read<{ accountId: string; balance: number }[]>(`/ledger/balances?${query}`);
    return new Map(balances.map(({ accountId, balance }) => [accountId, Math.round(balance * 100)]));
  }

  async total() {
    return [...(await this.balances()).values()].reduce((sum, balance) => sum + balance, 0);
  }

  /** Everything that must not change because of somebody else. */
  async everything() {
    const paths = [
      '/payments/summary',
      '/payments?size=50',
      '/fraud/summary',
      '/fraud/alerts',
      '/notifications?size=50',
      '/notifications/summary',
    ];
    const answers: unknown[] = [];
    for (const path of paths) {
      answers.push(await this.read(path));
    }
    return JSON.stringify([answers, [...(await this.balances())].sort()]);
  }

  /** The same, as soon as the events about the visitor's own payments have arrived everywhere. */
  async settled() {
    let latest = '';
    await expect
      .poll(
        async () => {
          const previous = latest;
          latest = await this.everything();
          return latest === previous;
        },
        { intervals: [2000], timeout: 30_000 },
      )
      .toBe(true);
    return latest;
  }

  async pay(from: string, to: string, amount: string) {
    await this.page.getByRole('button', { name: 'New payment' }).click();
    await chooseAccount(this.page, 'From account', from);
    await chooseAccount(this.page, 'To account', to);
    await this.page.getByLabel('Amount').fill(amount);
    await this.page.getByRole('button', { name: 'Review payment' }).click();
    await this.page.getByRole('button', { name: /^Pay \$/ }).click();
    await expect(this.page.getByText('Payment completed')).toBeVisible();
  }
}
