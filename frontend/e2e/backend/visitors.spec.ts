import { type Browser, type BrowserContext, expect, type Page, test } from '@playwright/test';

import { chooseAccount } from '../support/pages';

/*
 * Real visitors: each one is a browser of its own with its own cookies, and gets a real workspace.
 * An address may launch five demos within an hour, or ten if it did not launch any before, so these
 * tests use as few as possible.
 */
const API = '/api/v1';

type Account = { id: string; customerName: string; accountType: string };

class Visitor {
  readonly context: BrowserContext;
  readonly page: Page;

  private constructor(context: BrowserContext, page: Page) {
    this.context = context;
    this.page = page;
  }

  static async launch(browser: Browser): Promise<Visitor> {
    const context = await browser.newContext();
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

test('two visitors have workspaces of their own until they leave', async ({ browser }) => {
  test.setTimeout(180_000);
  const [first, second] = await Promise.all([Visitor.launch(browser), Visitor.launch(browser)]);

  await test.step('each one has five customers and $25,000', async () => {
    for (const visitor of [first, second]) {
      const names = new Set((await visitor.accounts()).map(({ customerName }) => customerName));
      expect([...names].sort()).toEqual([
        'Alex Morgan',
        'Daniel Carter',
        'Ethan Brooks',
        'Olivia Bennett',
        'Sarah Mitchell',
      ]);
      expect(await visitor.total()).toBe(2_500_000);
    }
    const ids = new Set((await first.accounts()).map(({ id }) => id));
    expect((await second.accounts()).filter(({ id }) => ids.has(id))).toEqual([]);
  });

  await test.step('the cookie is out of reach for scripts and other websites', async () => {
    const [cookie, ...others] = await first.context.cookies();
    expect(others).toEqual([]);
    expect(cookie).toMatchObject({ httpOnly: true, sameSite: 'Strict', path: '/' });
    expect(await first.page.evaluate(() => document.cookie)).toBe('');
  });

  const before = await second.settled();
  await test.step('a payment of one changes nothing for the other', async () => {
    await first.pay('Daniel Carter', 'Sarah Mitchell', '200');
    await first.page.getByRole('link', { name: 'View details' }).click();
    await expect(first.page.getByRole('heading', { level: 1 })).toHaveText('$200.00');
    expect(await first.total()).toBe(2_500_000);
    expect(await second.everything()).toBe(before);
  });

  const oldPayment = new URL(first.page.url()).pathname;
  await test.step('the ID of a payment opens nothing for the other', async () => {
    await second.page.goto(oldPayment);
    await expect(second.page.getByText('Payment not found')).toBeVisible();
    expect((await second.get(oldPayment)).status()).toBe(404);
  });

  await test.step('the same idempotency key makes one payment in each workspace', async () => {
    const key = crypto.randomUUID();
    for (const visitor of [first, second]) {
      const [from, to] = await visitor.accounts();
      const request = {
        sourceAccountId: from!.id,
        destinationAccountId: to!.id,
        amount: '1.23',
        currency: 'USD',
      };
      const answers = [
        await visitor.post('/payments', key, request),
        await visitor.post('/payments', key, request),
      ];
      const [payment, repeated] = (await Promise.all(answers.map((answer) => answer.json()))) as {
        id: string;
      }[];
      expect(repeated?.id).toBe(payment?.id);
      const { content } = await visitor.read<{ content: { id: string; amount: number }[] }>(
        '/payments?size=50',
      );
      expect(content.filter(({ amount }) => amount === 1.23)).toHaveLength(1);
    }
  });

  const beforeReset = await second.settled();
  await test.step('a reset opens a new workspace in all tabs, and the old one is out of reach', async () => {
    const otherTab = await first.context.newPage();
    await otherTab.goto(oldPayment);
    await expect(otherTab.getByRole('heading', { level: 1 })).toHaveText('$200.00');
    await first.page.getByRole('button', { name: /Sandbox/ }).click();
    await first.page.getByRole('menuitem', { name: 'Reset Demo' }).click();
    await first.page.getByRole('alertdialog').getByRole('button', { name: 'Reset Demo' }).click();
    await expect(first.page.getByRole('heading', { name: 'Preparing your sandbox' })).toBeVisible();
    await first.seesDashboard();
    await expect(otherTab.getByRole('heading', { level: 1, name: 'Overview' })).toBeVisible();
    await expect(otherTab).toHaveURL('/');
    expect((await first.get(oldPayment)).status()).toBe(404);
    expect(await first.total()).toBe(2_500_000);
    await otherTab.close();
  });

  await test.step('somebody who has left cannot come back', async () => {
    const cookies = await first.context.cookies();
    await first.page.getByRole('button', { name: /Sandbox/ }).click();
    await first.page.getByRole('menuitem', { name: 'Exit Demo' }).click();
    await expect(first.page.getByRole('heading', { name: 'Explore PayEngine' })).toBeVisible();
    await first.context.addCookies(cookies);
    expect((await first.get('/accounts')).status()).toBe(401);
    await first.page.goto('/accounts');
    await expect(first.page.getByRole('heading', { name: 'Explore PayEngine' })).toBeVisible();
  });

  expect(await second.everything()).toBe(beforeReset);
  expect(await second.total()).toBe(2_500_000);
});

test('without a session there is no data, not even that of this computer', async ({ page, request }) => {
  await page.goto('/payments');
  await expect(page.getByRole('heading', { name: 'Explore PayEngine' })).toBeVisible();
  for (const path of ['/accounts', '/payments', '/payments/summary', '/ledger/balances', '/fraud/alerts']) {
    const response = await request.get(`${API}${path}`);
    expect(response.status(), path).toBe(401);
  }
});
