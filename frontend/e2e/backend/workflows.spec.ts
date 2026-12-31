import { expect, type Page, test } from '@playwright/test';

import { chooseAccount } from '../support/pages';

const API = '/api/v1';

/*
 * The fraud rules are real as well. They hold the sixth payment of an account within a minute and
 * more than $15,000 within a day, so every run needs a new environment with new demo data, and the
 * payments come from different accounts.
 */
const problems: string[] = [];

// These tests click faster than a person and sometimes reach the read limit of the gateway. The
// application then waits as long as the gateway asks for, so the tests need no pauses.

test.beforeEach(async ({ page }) => {
  problems.length = 0;
  // The demo data is in the development workspace.
  await page.goto('/');
  await page.getByRole('button', { name: 'Open it' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Overview' })).toBeVisible();
  page.on('pageerror', (error) => problems.push(error.message));
  page.on('console', (message) => {
    // The browser reports every answer from 400 on. The tests look at those themselves.
    if (message.type() === 'error' && !message.text().startsWith('Failed to load resource')) {
      problems.push(message.text());
    }
  });
});

test.afterEach(() => expect(problems).toEqual([]));

async function pay(page: Page, from: string, to: string, amount: string) {
  await page.getByRole('button', { name: 'New payment' }).click();
  await chooseAccount(page, 'From account', from);
  await chooseAccount(page, 'To account', to);
  await page.getByLabel('Amount').fill(amount);
  await page.getByRole('button', { name: 'Review payment' }).click();
  await page.getByRole('button', { name: /^Pay \$/ }).click();
}

/** Reads something without the application, and waits if the gateway asks for it. */
async function read<T>(page: Page, path: string): Promise<T> {
  let body: unknown;
  await expect(async () => {
    const response = await page.request.get(`${API}${path}`, {
      headers: { 'X-Development-Access': 'true' },
    });
    expect(response.status()).toBe(200);
    body = await response.json();
  }).toPass({ timeout: 10_000 });
  return body as T;
}

async function balanceOf(page: Page, name: string): Promise<number> {
  const accounts = await read<{ content: { id: string }[] }>(
    page,
    `/accounts?search=${encodeURIComponent(name)}`,
  );
  const { balance } = await read<{ balance: number }>(
    page,
    `/ledger/accounts/${accounts.content[0]!.id}/balance`,
  );
  return Math.round(balance * 100);
}

test('every page shows the data of the services', async ({ page }) => {
  await page.goto('/');
  await expect(page.getByRole('button', { name: 'Notifications, 4 unread' })).toBeVisible();
  await expect(
    page.getByRole('button', { name: /^Net volume.*\$[\d,]+\.\d{2} before refunds$/ }),
  ).toBeVisible();
  // All demo payments are new, so they are shown by the hour.
  await expect(page.getByRole('button', { name: 'Hourly' })).toHaveAttribute('aria-pressed', 'true');
  await expect(page.getByRole('table', { name: 'Recent payments' })).toContainText('Olivia Bennett');
  for (const [link, content] of [
    ['Accounts', 'Alex Morgan'],
    ['Payments', 'PAY-'],
    ['Ledger', 'Choose an account'],
    ['Fraud Monitor', 'High amount'],
    ['Reconciliation', 'Payments examined'],
  ] as const) {
    await page.getByRole('navigation').getByRole('link', { name: link }).click();
    await expect(page.getByRole('main')).toContainText(content);
    await expect(page.getByRole('main').getByRole('alert')).toHaveCount(0);
  }
  await page.goto('/notifications');
  await expect(page.getByRole('main')).toContainText('Payment completed');
});

test('a payment and its refund reach the ledger and the customer', async ({ page }) => {
  const before = await balanceOf(page, 'Noah Mitchell');
  await page.goto('/payments');
  await pay(page, 'Noah Mitchell', 'Alex Morgan', '12.34');
  await expect(page.getByText('Payment completed')).toBeVisible();
  expect(await balanceOf(page, 'Noah Mitchell')).toBe(before - 1234);

  await page.getByRole('link', { name: 'View details' }).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('$12.34');
  await page.getByRole('button', { name: 'Refund payment' }).click();
  await page.getByLabel('Reason').fill('Browser test');
  await page.getByRole('button', { name: 'Refund $12.34' }).click();
  await expect(page.getByText('Refund completed')).toBeVisible();
  expect(await balanceOf(page, 'Noah Mitchell')).toBe(before);

  await page.goto('/ledger');
  await chooseAccount(page, 'Account', 'Noah Mitchell');
  await page
    .getByRole('button', { name: /^Reversal/ })
    .first()
    .click();
  const drawer = page.getByRole('dialog', { name: 'Ledger transaction' });
  await expect(drawer.getByRole('row', { name: /^Total/ })).toHaveText(/\$12\.34\$12\.34/);
  await expect(drawer).toContainText('Alex Morgan');

  // The notification comes through Kafka, a moment later.
  await expect(async () => {
    await page.goto('/notifications');
    await expect(page.getByRole('main')).toContainText('$12.34', { timeout: 1000 });
  }).toPass({ timeout: 20_000 });
  const unread = page.getByRole('button', { name: /^Mark as read/ });
  const count = await unread.count();
  await unread.first().click();
  await expect(unread).toHaveCount(count - 1);
});

test('a payment without an answer is found again with the same key', async ({ page }) => {
  const before = await balanceOf(page, 'Sophia Carter');
  const keys: (string | undefined)[] = [];
  await page.goto('/');
  await page.route('**/api/v1/payments', async (route) => {
    if (route.request().method() !== 'POST') {
      return route.fallback();
    }
    keys.push(route.request().headers()['idempotency-key']);
    if (keys.length > 1) {
      return route.fallback();
    }
    await route.fetch(); // The service makes the payment, and the browser never hears of it.
    return route.abort('connectionreset');
  });
  await pay(page, 'Sophia Carter', 'Noah Mitchell', '7.50');
  await expect(page.getByText('We could not confirm this payment yet.')).toBeVisible();
  await page.reload();
  await page.getByRole('button', { name: 'Show payment' }).click();
  await page.getByRole('button', { name: 'Check payment' }).click();
  await expect(page.getByText('Payment completed')).toBeVisible();
  expect(keys).toHaveLength(2);
  expect(keys[0]).toBe(keys[1]);
  expect(await balanceOf(page, 'Sophia Carter')).toBe(before - 750);
});

test('held and declined payments move nothing', async ({ page }) => {
  const before = await balanceOf(page, 'Ethan Parker');
  await page.goto('/payments');
  await pay(page, 'Ethan Parker', 'Alex Morgan', '5000');
  await expect(page.getByText('Payment held for review')).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await pay(page, 'Ethan Parker', 'Alex Morgan', '10000');
  await expect(page.getByText('Payment declined')).toBeVisible();
  await expect(page.getByRole('dialog')).not.toContainText(/fraud|risk|rule/i);
  expect(await balanceOf(page, 'Ethan Parker')).toBe(before);
});

test('a new account gets an empty wallet and can then receive a payment', async ({ page }) => {
  const last = `Example ${Date.now()}`;
  await page.goto('/accounts');
  await page.getByRole('button', { name: 'New account' }).click();
  await page.getByLabel('First name').fill('Taylor');
  await page.getByLabel('Last name').fill(last);
  await page.getByLabel('Email').fill(`taylor.${Date.now()}@example.com`);
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByText('Its wallet is ready and empty.')).toBeVisible({ timeout: 15_000 });
  await page.getByRole('link', { name: 'View account' }).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(`Taylor ${last}`);
  expect(await balanceOf(page, last)).toBe(0);

  await page.goto('/payments');
  await pay(page, 'Olivia Bennett', `Taylor ${last}`, '3.21');
  await expect(page.getByText('Payment completed')).toBeVisible();
  expect(await balanceOf(page, last)).toBe(321);
});
