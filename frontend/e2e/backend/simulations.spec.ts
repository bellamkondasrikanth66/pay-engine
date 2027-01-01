import { expect, type Page, test } from '@playwright/test';

import { Visitor } from './visitor';

type Run = {
  id: string;
  status: string;
  evidence: { payments: { id: string }[]; ledgerTransactions: { id: string; type: string }[] };
};

async function start(page: Page, scenario: string) {
  await page.goto(`/simulations/${scenario}`);
  await page.getByRole('button', { name: /^Run Simulation/ }).click();
  await page.getByRole('button', { name: 'Run now' }).click();
  await expect(page).toHaveURL(/\?run=/);
  return new URL(page.url()).searchParams.get('run')!;
}

const seesResult = (page: Page) =>
  expect(page.getByRole('region', { name: 'Run' }).getByText('Passed', { exact: true })).toBeVisible({
    timeout: 60_000,
  });

test('two visitors simulate at the same time, and a reset leaves nothing behind', async ({ browser }) => {
  test.setTimeout(240_000);
  const [first, second] = await Promise.all([Visitor.launch(browser), Visitor.launch(browser)]);
  const before = [await first.settled(), await second.settled()];

  const runs = await test.step('both start the same simulation', () =>
    Promise.all([first, second].map(({ page }) => start(page, 'duplicate-payment'))));
  for (const { page } of [first, second]) {
    await seesResult(page);
    await expect(page.getByRole('row', { name: /^Net change/ })).toContainText('-$100.00');
  }

  await test.step('five requests made one payment and one transfer', async () => {
    const run = await first.read<Run>(`/simulation-runs/${runs[0]}`);
    expect(run.evidence.payments).toHaveLength(1);
    expect(run.evidence.ledgerTransactions.map(({ type }) => type)).toEqual(['TRANSFER']);
  });

  await test.step('a reload shows the same run and starts nothing', async () => {
    await first.page.reload();
    await seesResult(first.page);
    expect((await first.read<{ totalElements: number }>('/simulation-runs')).totalElements).toBe(1);
  });

  await test.step('neither sees the run of the other, and no account of a visitor has changed', async () => {
    expect((await second.get(`/simulation-runs/${runs[0]}`)).status()).toBe(404);
    expect((await first.get(`/simulation-runs/${runs[1]}`)).status()).toBe(404);
    expect([await first.settled(), await second.settled()]).toEqual(before);
  });

  await test.step('a recording is clearly marked and starts nothing', async () => {
    await second.page.goto('/simulations/lost-response?view=recording');
    await expect(second.page.getByRole('heading', { name: 'Recorded result' })).toBeVisible();
    await expect(second.page.getByText('Recorded demonstration').first()).toBeVisible();
    expect((await second.read<{ totalElements: number }>('/simulation-runs')).totalElements).toBe(1);
  });

  const interrupted = await test.step('a lost answer leaves the outcome open', async () => {
    const run = await start(first.page, 'lost-response');
    await expect(first.page.getByText('Pending recovery', { exact: true }).first()).toBeVisible({
      timeout: 30_000,
    });
    return run;
  });

  await test.step('a reset in the middle opens a workspace without runs', async () => {
    await first.page.getByRole('button', { name: /Sandbox/ }).click();
    await first.page.getByRole('menuitem', { name: 'Reset Demo' }).click();
    await first.page.getByRole('alertdialog').getByRole('button', { name: 'Reset Demo' }).click();
    await expect(first.page.getByRole('heading', { name: 'Preparing your sandbox' })).toBeVisible();
    await first.seesDashboard();
    expect((await first.get(`/simulation-runs/${interrupted}`)).status()).toBe(404);
    expect((await first.read<{ totalElements: number }>('/simulation-runs')).totalElements).toBe(0);
    expect(await first.total()).toBe(2_500_000);
  });

  await test.step('the other visitor gets through a failure', async () => {
    await start(second.page, 'lost-response');
    await seesResult(second.page);
    await expect(second.page.getByText('Ledger committed the transfer')).toBeVisible();
    expect(await second.settled()).toBe(before[1]);
  });
});
