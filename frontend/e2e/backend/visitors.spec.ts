import { expect, test } from '@playwright/test';

import { API, Visitor } from './visitor';

/*
 * An address may launch five demos within an hour, or ten if it did not launch any before, so these
 * tests use as few as possible.
 */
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
