import { expect, type Request, test } from '@playwright/test';

import { seesResult, start } from './runs';
import { Visitor } from './visitor';

type Run = {
  id: string;
  status: string;
  evidence: { payments: { id: string }[]; ledgerTransactions: { id: string; type: string }[] };
};

/** One result of each scenario that only the evidence of a real run can have put into its diagram. */
const SCENARIOS: Record<string, string | RegExp> = {
  'duplicate-payment': 'Four duplicates recognized',
  'concurrent-payments': 'Three payments rejected',
  'insufficient-balance': 'Only $100.00 available',
  'high-value-payment': 'Payment held for review',
  'fraudulent-payment': 'Payment refused',
  'lost-response': 'Existing transfer found',
  'service-outage': /One retry needed|retries needed/,
  'delayed-notification': 'Event confirmed',
  'payment-refund': '$200.00 returned',
  'financial-integrity': '9 of 9 checks passed',
};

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

  await test.step('a visual replay makes no payment, starts no run and changes no record', async () => {
    const { page } = first;
    const state = async () =>
      JSON.stringify([
        await first.read(`/simulation-runs/${runs[0]}`),
        (await first.read<{ usedRuns: number }>('/simulations')).usedRuns,
        await first.settled(),
      ]);
    const recorded = await state();
    const sent: string[] = [];
    const listen = (request: Request) => {
      if (request.method() !== 'GET' || request.url().includes('/simulation')) {
        sent.push(`${request.method()} ${request.url()}`);
      }
    };
    page.on('request', listen);
    const replay = page.getByRole('group', { name: 'Visual replay' });
    const end = replay.getByText(/^Step (\d+) of \1$/);
    await replay.getByText('2x').click();
    for (let time = 0; time < 2; time++) {
      await replay.getByRole('button', { name: 'Play', exact: true }).click();
      await replay.getByRole('button', { name: 'Pause' }).click();
      await replay.getByRole('button', { name: 'Play', exact: true }).click();
      await expect(end).toBeVisible({ timeout: 20_000 });
    }
    page.off('request', listen);
    expect(sent).toEqual([]);
    expect(new URL(page.url()).searchParams.get('run')).toBe(runs[0]);
    expect(await state()).toBe(recorded);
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
    await second.page.getByRole('tab', { name: 'Execution Details' }).click();
    await expect(second.page.getByText('Ledger committed the transfer')).toBeVisible();
    expect(await second.settled()).toBe(before[1]);
  });
});

test('every scenario is drawn from what the services have recorded', async ({ browser }) => {
  test.setTimeout(240_000);
  const visitor = await Visitor.launch(browser);
  const { page } = visitor;
  const before = await visitor.settled();
  for (const [scenario, outcome] of Object.entries(SCENARIOS)) {
    await test.step(scenario, async () => {
      await start(page, scenario);
      await seesResult(page);
      const diagram = page.getByRole('img', { name: /^Diagram of the transaction flow/ });
      await expect(diagram.getByText(outcome).first()).toBeVisible();
      await expect(page.getByRole('region', { name: 'Verification' })).toContainText(
        /(\d+) of \1 checks passed/,
      );
      await expect(page.getByRole('group', { name: 'Visual replay' })).toBeVisible();
    });
  }
  expect(await visitor.settled()).toEqual(before);
});
