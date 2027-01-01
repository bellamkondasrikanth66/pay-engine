import { act, screen, waitFor, within } from '@testing-library/react';
import type { UserEvent } from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';

import { FakeGateway, problem } from '@/test/gateway/fakeGateway';
import { renderApp } from '@/test/render';

import { MAX_POLLS, pollDelay } from './polling';
import { explain } from './scenarios';
import { describeRunStatus, formatDuration, isFinished } from './status';

const START = '/api/v1/simulations/:id/runs';

/** The documents of the repository, without reading them */
const DOCUMENTS = Object.keys(import.meta.glob('../../../../docs/**/*.md'));

const SCENARIOS = [
  'duplicate-payment',
  'concurrent-payments',
  'insufficient-balance',
  'high-value-payment',
  'fraudulent-payment',
  'lost-response',
  'service-outage',
  'delayed-notification',
  'payment-refund',
  'financial-integrity',
];

const SECONDS = { timeout: 5_000 };

const heading = (name: string) => screen.findByRole('heading', { level: 1, name: new RegExp(`^${name}`) });

/** Opens the finished or unfinished run of a scenario. */
async function openRun(scenario: string, status = 'PASSED', tab = '') {
  const gateway = new FakeGateway();
  const { id } = gateway.simulations.add(scenario, status);
  const view = renderApp(`/simulations/${scenario}?run=${id}${tab && `&tab=${tab}`}`, gateway);
  await screen.findByRole('region', { name: 'Run' });
  return { ...view, id: id! };
}

/** The card at the top of a run, which says how it ended. */
const summary = () => screen.getByRole('region', { name: /^(Result|Progress)$/ });

/** Waits for the status of the run. */
const seesStatus = (label: string, options?: { timeout: number }) =>
  waitFor(() => expect(within(summary()).getByText(label)).toBeVisible(), options);

/** What a check of the details tab expects, has found and concludes. */
const check = (name: string) => {
  const row = screen.getByRole('row', { name: new RegExp(`^${name}`) });
  const withoutLabels = (cell: HTMLElement) => cell.textContent.replace(/^(Expected|Actual) /, '').trim();
  return within(row).getAllByRole('cell').map(withoutLabels);
};

const titlesOfTimeline = () =>
  within(screen.getByRole('region', { name: 'Execution timeline' }))
    .getAllByRole('listitem')
    .map((item) => item.querySelector('p')?.textContent);

const openTab = (user: UserEvent, name: string) => user.click(screen.getByRole('tab', { name }));

async function openAndConfirm(gateway: FakeGateway, scenario = 'duplicate-payment') {
  const view = renderApp(`/simulations/${scenario}`, gateway);
  await view.user.click(await screen.findByRole('button', { name: /^Run/ }));
  const dialog = await screen.findByRole('alertdialog');
  await view.user.click(within(dialog).getByRole('button', { name: 'Run now' }));
  return view;
}

describe('the catalog', () => {
  it('shows every scenario with its kind of execution', async () => {
    const { gateway } = renderApp('/simulations');
    await heading('Simulation Lab');
    const list = await screen.findByRole('list', { name: 'Scenarios' });
    expect(within(list).getAllByRole('heading', { level: 3 })).toHaveLength(10);
    expect(within(list).getAllByText('Live transaction')).toHaveLength(7);
    expect(within(list).getAllByText('Controlled failure')).toHaveLength(3);
    expect(
      screen.getByText('Simulations use isolated virtual accounts and do not affect your demo balances.'),
    ).toBeVisible();
    expect(await screen.findByText('No runs yet')).toBeVisible();
    expect(gateway.received('POST', START)).toHaveLength(0);
  });

  it('begins with the scenarios that explain the most', async () => {
    renderApp('/simulations');
    const list = await screen.findByRole('list', { name: 'Scenarios' });
    const titles = within(list)
      .getAllByRole('heading', { level: 3 })
      .map(({ textContent }) => textContent);
    expect(titles.slice(0, 3)).toEqual(['Duplicate Payment', 'Concurrent Payments', 'Lost Payment Response']);
    expect(within(list).getAllByText('Featured')).toHaveLength(3);
  });

  it('has an explanation for every scenario', async () => {
    renderApp('/simulations');
    const list = await screen.findByRole('list', { name: 'Scenarios' });
    for (const link of within(list).getAllByRole('link')) {
      const scenario = link.getAttribute('href')!.split('/').at(-1)!;
      expect(explain(scenario), scenario).toBeDefined();
    }
  });

  it('can be filtered by category, which a link remembers', async () => {
    const { user, router } = renderApp('/simulations');
    await user.click(await screen.findByRole('button', { name: 'Fraud detection' }));
    const titles = () => screen.getAllByRole('heading', { level: 3 }).map(({ textContent }) => textContent);
    expect(titles()).toEqual(['High-Value Payment Review', 'Fraudulent Payment Detection']);
    expect(screen.getByRole('button', { name: 'Fraud detection' })).toHaveAttribute('aria-pressed', 'true');
    expect(router.state.location.search).toBe('?category=fraud-detection');
    await user.click(screen.getByRole('button', { name: 'All scenarios' }));
    expect(titles()).toHaveLength(10);
  });

  it('leads to earlier results', async () => {
    const gateway = new FakeGateway();
    gateway.simulations.add('payment-refund');
    gateway.simulations.add('concurrent-payments', 'INCONCLUSIVE');
    const { user } = renderApp('/simulations', gateway);
    const table = await screen.findByRole('table', { name: 'Recent runs' });
    expect(within(table).getAllByRole('row')).toHaveLength(3);
    expect(within(table).getByText('Inconclusive')).toBeVisible();
    expect(screen.getByText('2 of 20 simulations used')).toBeVisible();
    await user.click(screen.getByRole('link', { name: /^Last result of Payment Reversal and Refund/ }));
    await heading('Payment Reversal and Refund');
    expect(await screen.findByRole('heading', { name: 'Result' })).toBeVisible();
  });

  it('explains why nothing can be started', async () => {
    const gateway = new FakeGateway();
    gateway.simulations.usedRuns = 20;
    renderApp('/simulations', gateway);
    expect(await screen.findByText(/All 20 simulations of this workspace are used up/)).toBeVisible();
    for (const button of screen.getAllByRole('button', { name: /^Run Simulation/ })) {
      expect(button).toBeDisabled();
    }
  });

  it('shows why one scenario is not available', async () => {
    const gateway = new FakeGateway();
    const unavailableReason = 'Controlled failures are switched off here.';
    gateway.simulations.changes['lost-response'] = { available: false, unavailableReason };
    renderApp('/simulations', gateway);
    expect(await screen.findByText(unavailableReason)).toBeVisible();
    expect(screen.getByRole('button', { name: /^Run Simulation: Lost/ })).toBeDisabled();
    expect(screen.getByRole('button', { name: /^Run Simulation: Duplicate/ })).toBeEnabled();
  });

  it('links to a run that is still going on', async () => {
    const gateway = new FakeGateway();
    gateway.simulations.add('lost-response', 'PENDING_RECOVERY');
    renderApp('/simulations', gateway);
    expect(await screen.findByRole('link', { name: 'View Lost Payment Response' })).toBeVisible();
    expect(screen.getByRole('button', { name: /^Run Simulation: Duplicate/ })).toBeDisabled();
  });
});

describe('the page before the first run', () => {
  it('shows what would happen, and no result', async () => {
    renderApp('/simulations/duplicate-payment');
    await heading('Duplicate Payment');
    const preview = screen.getByRole('region', { name: 'Scenario preview' });
    expect(preview).toHaveTextContent('Not executed yet');
    expect(preview).toHaveTextContent(
      'Initial balance$500.00Payment amount$100.00Requests5Estimated durationAbout 0.7 sSimulations left20 of 20',
    );
    expect(screen.getByRole('region', { name: 'Expected flow' })).toBeVisible();
    expect(screen.getByRole('region', { name: 'Expected outcome' })).toHaveTextContent(
      'One payment is stored',
    );
    const facts = screen.getByRole('region', { name: 'Before you run it' });
    for (const fact of [
      'Durable idempotency',
      '$100.00 moves once',
      'One simulation and 1 of the 100 payments',
      'Ledger Service',
    ]) {
      expect(facts).toHaveTextContent(fact);
    }
    expect(screen.queryByText(/Passed|checks passed|Total balance preserved/)).toBeNull();
    expect(screen.queryByRole('group', { name: /replay/ })).toBeNull();
  });

  it('does not call a check that only reads a payment', async () => {
    renderApp('/simulations/financial-integrity');
    await heading('Financial Integrity Check');
    expect(screen.getByRole('region', { name: 'Scenario preview' })).toHaveTextContent('AccessRead-only');
    expect(screen.getByRole('region', { name: 'Before you run it' })).toHaveTextContent(
      'Quota consumptionOne simulation',
    );
  });
});

describe('the explanation', () => {
  it.each(SCENARIOS)('of %s is complete', async (scenario) => {
    renderApp(`/simulations/${scenario}?tab=explanation`);
    const card = await screen.findByRole('region', { name: 'How it works' });
    for (const part of [
      'Business problem',
      'Why it occurs',
      'Engineering concept',
      'How PayEngine handles it',
      'Without this protection',
      'Engineering takeaway',
    ]) {
      const text = within(card).getByRole('heading', { name: part }).nextElementSibling?.textContent;
      expect(text, part).toMatch(/^[A-Z$].{20,}[.?]$/);
    }
    const implementation = screen.getByRole('region', { name: 'Technical implementation' });
    expect(within(implementation).getAllByRole('listitem').length).toBeGreaterThan(5);
    for (const link of within(implementation).getAllByRole('link')) {
      const path = link.getAttribute('href')!.split('/blob/main/')[1];
      expect(DOCUMENTS).toContain(`../../../../${path}`);
    }
    expect(screen.getByRole('region', { name: 'Initial configuration' })).toBeVisible();
    expect(screen.getByRole('region', { name: 'Expected outcome' })).toBeVisible();
  });
});

describe('starting a simulation', () => {
  it('needs a confirmation that names the financial impact', async () => {
    const { user, gateway } = renderApp('/simulations/duplicate-payment');
    await heading('Duplicate Payment');
    await user.click(screen.getByRole('button', { name: /^Run/ }));
    const dialog = await screen.findByRole('alertdialog', { name: /Duplicate Payment/ });
    expect(dialog).toHaveTextContent('$100.00 moves once');
    expect(dialog).toHaveTextContent('1 of the 100 payments');
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(gateway.received('POST', START)).toHaveLength(0);
  });

  it('sends one request however fast somebody clicks', async () => {
    const gateway = new FakeGateway();
    let answer: () => void = () => undefined;
    const wait = new Promise<void>((resolve) => (answer = resolve));
    gateway.on('POST', START, async (request) => {
      await wait;
      return gateway.simulations.handle(request)!;
    });
    const { user } = await openAndConfirm(gateway);
    const button = screen.getByRole('button', { name: 'Starting' });
    expect(button).toBeDisabled();
    await user.click(button);
    await user.keyboard('{Escape}');
    expect(screen.getByRole('alertdialog')).toBeVisible();
    answer();
    expect(await screen.findByRole('heading', { name: 'Progress' })).toBeVisible();
    expect(gateway.received('POST', START)).toHaveLength(1);
  });

  it('repeats an unanswered request with the same key, so that nothing starts twice', async () => {
    const gateway = new FakeGateway();
    let lost = 0;
    gateway.on('POST', START, (request) => {
      const answer = gateway.simulations.handle(request)!;
      return lost++ === 0 ? 'no-answer' : answer;
    });
    const { user } = await openAndConfirm(gateway);
    expect(await screen.findByText('Not confirmed yet')).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByRole('heading', { name: 'Progress' })).toBeVisible();
    const keys = gateway.received('POST', START).map(({ headers }) => headers['idempotency-key']);
    expect(keys).toHaveLength(2);
    expect(new Set(keys).size).toBe(1);
    expect(gateway.simulations.runs).toHaveLength(1);
  });

  it('keeps the key if the gateway refuses the repetition of an unanswered request', async () => {
    const answers = [
      'no-answer' as const,
      problem(429, 'RATE_LIMIT_EXCEEDED', 'Too many.', { outcome: 'NOT_PERFORMED' }),
    ];
    const gateway = new FakeGateway().on('POST', START, () => answers.shift() ?? 'no-answer');
    const { user } = await openAndConfirm(gateway);
    for (let attempt = 0; attempt < 2; attempt++) {
      await user.click(await screen.findByRole('button', { name: 'Try again' }));
    }
    await screen.findByRole('button', { name: 'Try again' });
    const keys = gateway.received('POST', START).map(({ headers }) => headers['idempotency-key']);
    expect(keys).toHaveLength(3);
    expect(new Set(keys).size).toBe(1);
  });

  it('uses a new key after a refusal and shows its reason', async () => {
    const detail = 'Other visitors are running simulations right now.';
    const gateway = new FakeGateway().on('POST', START, () =>
      problem(503, 'SIMULATION_CAPACITY_REACHED', detail),
    );
    const { user } = await openAndConfirm(gateway);
    expect(await screen.findByRole('alert')).toHaveTextContent(detail);
    await user.click(screen.getByRole('button', { name: 'Try again' }));
    await waitFor(() => expect(gateway.received('POST', START)).toHaveLength(2));
    const keys = gateway.received('POST', START).map(({ headers }) => headers['idempotency-key']);
    expect(new Set(keys).size).toBe(2);
  });

  it('never happens by opening or reloading a page', async () => {
    const gateway = new FakeGateway();
    gateway.simulations.result = 'RUNNING';
    const { id } = gateway.simulations.add('duplicate-payment', 'RUNNING');
    for (const path of [
      '/simulations',
      '/simulations/duplicate-payment',
      `/simulations/duplicate-payment?run=${id}`,
    ]) {
      const { unmount } = renderApp(path, gateway);
      await screen.findByRole('heading', { level: 1 });
      await screen.findAllByText(/Running|still running/);
      unmount();
    }
    expect(gateway.received('POST', START)).toHaveLength(0);
  });
});

describe('a run', () => {
  it('is followed until the evidence is complete', async () => {
    const { router, user } = await openAndConfirm(new FakeGateway());
    expect(await screen.findByRole('heading', { name: 'Progress' })).toBeVisible();
    expect(within(summary()).queryByText('Passed')).toBeNull();
    expect(router.state.location.search).toMatch(/^\?run=/);

    const result = await screen.findByRole('heading', { name: 'Result' }, SECONDS);
    expect(summary()).toHaveTextContent('Requests sent5Duplicates recognized4Ledger transfers1');
    expect(summary()).toHaveTextContent(
      'Five requests resulted in one payment. Only $100.00 was transferred.',
    );
    await seesStatus('Passed');
    await waitFor(() => expect(result).toHaveFocus());
    const balances = screen.getByRole('table', { name: 'Balances before and after' });
    expect(within(balances).getByRole('row', { name: /^Before/ })).toHaveTextContent('$500.00$0.00');
    expect(within(balances).getByRole('row', { name: /^After/ })).toHaveTextContent('$400.00$100.00');
    expect(within(balances).getByRole('row', { name: /^Net change/ })).toHaveTextContent('-$100.00+$100.00');
    expect(screen.getByRole('region', { name: 'Balances' })).toHaveTextContent(
      'Total balance preservedBoth accounts together: $500.00 before and after. One ledger posting of $100.00',
    );
    expect(screen.getByRole('region', { name: 'Verification' })).toHaveTextContent('8 of 8 checks passed');
    await openTab(user, 'Execution Details');
    expect(check('Ledger transfers')).toEqual(['1', '1', 'Passed']);
    await user.click(screen.getByRole('button', { name: 'Expand all' }));
    expect(titlesOfTimeline()).toEqual([
      'Simulation requested',
      'Simulation accounts prepared',
      'Virtual funds deposited',
      'Balances recorded: before',
      'Five payment requests submitted',
      'Duplicate requests recognized (Duplicate)',
      'Payment stored',
      'Payment checks started',
      'Checks passed, transfer requested',
      'Ledger committed the transfer (Done)',
      'Payment completed (Done)',
      'Balances recorded: after',
      'Simulation passed (Done)',
    ]);
  });

  it('shows all three moments of a refund', async () => {
    const gateway = new FakeGateway();
    const { id } = gateway.simulations.add('payment-refund');
    renderApp(`/simulations/payment-refund?run=${id}`, gateway);
    const balances = await screen.findByRole('table', { name: 'Balances before and after' });
    expect(within(balances).getByRole('row', { name: /^After payment/ })).toHaveTextContent('$300.00$200.00');
    expect(within(balances).getByRole('row', { name: /^After refund/ })).toHaveTextContent('$500.00$0.00');
    expect(within(balances).getByRole('row', { name: /^Net change/ })).toHaveTextContent('$0.00$0.00');
  });

  it('calls an expected refusal a success', async () => {
    const gateway = new FakeGateway();
    const { id } = gateway.simulations.add('insufficient-balance');
    const { user } = renderApp(`/simulations/insufficient-balance?run=${id}`, gateway);
    await seesStatus('Passed');
    expect(screen.getByRole('region', { name: 'Balances' })).toHaveTextContent('No ledger posting.');
    await openTab(user, 'Execution Details');
    const details = screen.getByRole('region', { name: 'Technical references' });
    expect(details).toHaveTextContent('HTTP 422');
    expect(details).toHaveTextContent('INSUFFICIENT_FUNDS');
  });

  it('shows the contradiction of a failed run', async () => {
    const gateway = new FakeGateway();
    const { id } = gateway.simulations.add('duplicate-payment', 'FAILED');
    const { user } = renderApp(`/simulations/duplicate-payment?run=${id}`, gateway);
    await seesStatus('Failed');
    expect(summary()).toHaveTextContent('1 of 8 checks failed. Ledger transfers: expected 1, found 2.');
    expect(within(summary()).queryByText('Passed')).toBeNull();
    expect(screen.getByRole('region', { name: 'Verification' })).toHaveTextContent(
      'Failed7 of 8 checks passedAt least one verification check failed.Ledger transfers: expected 1, actual 2',
    );
    await user.click(screen.getByRole('button', { name: 'View all checks and references' }));
    expect(screen.getByRole('tab', { name: 'Execution Details' })).toHaveFocus();
    expect(check('Ledger transfers')).toEqual(['1', '2', 'Failed']);
    expect(screen.getByRole('row', { name: /^Ledger transfers/ })).toHaveTextContent(
      'The services recorded 2 where 1 was expected.',
    );
  });

  it('never presents a pending recovery as a result', async () => {
    const gateway = new FakeGateway();
    gateway.simulations.result = 'PENDING_RECOVERY';
    await openAndConfirm(gateway, 'lost-response');
    await seesStatus('Pending recovery', SECONDS);
    expect(screen.getByText(/Waiting for the payment service to finish the payment/)).toBeVisible();
    expect(screen.getByText(/The result is not known yet/)).toBeVisible();
    expect(within(summary()).queryByText('Passed')).toBeNull();
    expect(screen.getByRole('button', { name: /^Run/ })).toBeDisabled();

    gateway.simulations.result = 'PASSED';
    await seesStatus('Passed', SECONDS);
    await waitFor(() => expect(screen.getByRole('button', { name: /^Run/ })).toBeEnabled());
    expect(gateway.received('POST', START)).toHaveLength(1);
  });

  it('says why it ended without a proof', async () => {
    const gateway = new FakeGateway();
    const { id } = gateway.simulations.add('service-outage', 'INCONCLUSIVE');
    const { user } = renderApp(`/simulations/service-outage?run=${id}`, gateway);
    await seesStatus('Inconclusive');
    expect(screen.getByText(/could not be confirmed in time/)).toBeVisible();
    expect(screen.getByRole('region', { name: 'Verification' })).toHaveTextContent(
      '7 values could not be read.',
    );
    await openTab(user, 'Execution Details');
    expect(check('Ledger transfers')).toEqual(['1', '—', 'Unavailable']);
    expect(screen.queryByText('Passed')).toBeNull();
  });

  it('has technical evidence without anything secret', async () => {
    const gateway = new FakeGateway();
    const { id } = gateway.simulations.add('duplicate-payment');
    const { user } = renderApp(`/simulations/duplicate-payment?run=${id}&tab=details`, gateway);
    const details = await screen.findByRole('region', { name: 'Technical references' });
    for (const text of [
      id!,
      'PAY-MQAN814K5Z7Z',
      '59077177-98e4-49a9-a5e0-2a20981063f7',
      '5 sent, 4 recognized as duplicates',
      '0.8 s (750 ms)',
    ]) {
      expect(details).toHaveTextContent(text);
    }
    expect(within(details).getAllByText('Duplicate recognized')).toHaveLength(4);
    expect(details).not.toHaveTextContent(/authorization|cookie|csrf|secret|exception/i);

    const button = within(details).getByRole('button', { name: `Copy run ID ${id}` });
    await user.click(button);
    expect(await navigator.clipboard.readText()).toBe(id);
    expect(within(button).getByRole('status')).toHaveTextContent('Copied');
    await waitFor(() => expect(within(button).getByRole('status')).toBeEmptyDOMElement(), SECONDS);
  });

  it('shows the full value of a reference next to the pointer or the focus', async () => {
    const { user, id } = await openRun('duplicate-payment', 'PASSED', 'details');
    act(() => screen.getByRole('button', { name: `Copy run ID ${id}` }).focus());
    expect(await screen.findByRole('tooltip')).toHaveTextContent(id);
    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('tooltip')).toBeNull());
  });

  it('lists the checks as pending until they are carried out', async () => {
    const { user } = await openRun('lost-response', 'PENDING_RECOVERY', 'details');
    const checks = screen.getByRole('region', { name: 'Verification checks' });
    const pending = within(checks).getAllByRole('listitem');
    expect(pending.length).toBeGreaterThan(0);
    for (const item of pending) {
      expect(item).toHaveTextContent(/Pending$/);
    }
    expect(within(checks).queryByText(/Passed|checks passed/)).toBeNull();
    await openTab(user, 'Overview');
    expect(screen.getByRole('region', { name: 'Verification' })).toHaveTextContent('Not verified yet');
  });

  it('hides the preparation in the timeline until somebody opens it', async () => {
    const { user } = await openRun('lost-response', 'PASSED', 'details');
    const preparation = screen.getByRole('button', { name: /^Preparation/ });
    expect(preparation).toHaveAttribute('aria-expanded', 'false');
    expect(titlesOfTimeline()[0]).toBe('Payment request sent');
    await user.click(preparation);
    expect(titlesOfTimeline()[0]).toBe('Simulation requested');
    await user.click(screen.getByRole('button', { name: 'Collapse all' }));
    expect(
      within(screen.getByRole('region', { name: 'Execution timeline' })).queryAllByRole('listitem'),
    ).toHaveLength(0);
  });

  it('cannot be found in another scenario or another workspace', async () => {
    const gateway = new FakeGateway();
    const { id } = gateway.simulations.add('duplicate-payment');
    const { unmount } = renderApp(`/simulations/lost-response?run=${id}`, gateway);
    expect(await screen.findByText('Run not found')).toBeVisible();
    unmount();
    renderApp('/simulations/lost-response?run=00000020-0000-4000-8000-000000009999', gateway);
    expect(await screen.findByText('Run not found')).toBeVisible();
  });

  it('can be read again after an error', async () => {
    const gateway = new FakeGateway();
    const { id } = gateway.simulations.add('duplicate-payment');
    gateway.on('GET', '/api/v1/simulation-runs/:id', () => problem(503, 'SERVICE_UNAVAILABLE', 'Not now.'));
    const { user } = renderApp(`/simulations/duplicate-payment?run=${id}`, gateway);
    expect(await screen.findByText('The run could not be loaded')).toBeVisible();
    gateway.restore();
    await user.click(screen.getByRole('button', { name: 'Try again' }));
    await seesStatus('Passed');
  });
});

describe('the tabs of a run', () => {
  it('show the same run without starting or loading anything', async () => {
    const { user, gateway, router, id } = await openRun('duplicate-payment');
    expect(screen.getByRole('tab', { name: 'Overview' })).toHaveAttribute('aria-selected', 'true');
    const requests = gateway.requests.length;
    await openTab(user, 'Execution Details');
    expect(screen.getByRole('region', { name: 'Execution timeline' })).toBeVisible();
    expect(router.state.location.search).toBe(`?run=${id}&tab=details`);
    await openTab(user, 'How It Works');
    expect(screen.getByRole('heading', { name: 'Business problem' })).toBeVisible();
    await openTab(user, 'Overview');
    expect(router.state.location.search).toBe(`?run=${id}`);
    await seesStatus('Passed');
    expect(gateway.requests).toHaveLength(requests);
  });

  it('can be used with the keyboard, and are remembered by the address', async () => {
    const { user } = await openRun('duplicate-payment', 'PASSED', 'details');
    const details = screen.getByRole('tab', { name: 'Execution Details' });
    expect(details).toHaveAttribute('aria-selected', 'true');
    details.focus();
    await user.keyboard('{ArrowRight}');
    const explanation = screen.getByRole('tab', { name: 'How It Works' });
    expect(explanation).toHaveFocus();
    await waitFor(() => expect(explanation).toHaveAttribute('aria-selected', 'true'));
    expect(screen.getByRole('tabpanel', { name: 'How It Works' })).toBeVisible();
  });

  it('say that there are no details before the first run', async () => {
    const { user } = renderApp('/simulations/duplicate-payment');
    await heading('Duplicate Payment');
    await openTab(user, 'Execution Details');
    expect(screen.getByText('Nothing was executed yet')).toBeVisible();
    expect(screen.queryByText('Passed')).toBeNull();
  });
});

describe('a recording', () => {
  it('always says that it is one', async () => {
    const gateway = new FakeGateway();
    const { user } = renderApp('/simulations/lost-response', gateway);
    await user.click(await screen.findByRole('link', { name: 'View recording' }));
    const recording = await screen.findByRole('region', { name: 'Recording' });
    expect(screen.getByText(/earlier test run and not .* something that happens now/)).toHaveTextContent(
      'PayEngine 0.1.0 (abc1234) was recorded on Dec 29',
    );
    expect(within(recording).getByText('Recorded demonstration', { selector: 'span' })).toBeVisible();
    expect(screen.queryByText('Controlled failure')).toBeNull();
    expect(screen.queryByText('Live transaction')).toBeNull();
    expect(gateway.received('POST', START)).toHaveLength(0);
    await user.click(screen.getByRole('link', { name: 'Close the recording' }));
    expect(screen.queryByText('Recorded demonstration')).toBeNull();
    expect(screen.getByText('Controlled failure')).toBeVisible();
  });

  it('is refused if it pretends to be live', async () => {
    const gateway = new FakeGateway();
    gateway.on('GET', '/api/v1/simulations/:id/recording', () => ({
      status: 200,
      body: {
        version: '0.1.0',
        commit: 'abc1234',
        capturedOn: '2026-12-29',
        environment: 'Test',
        run: gateway.simulations.add('lost-response'),
      },
    }));
    renderApp('/simulations/lost-response?view=recording', gateway);
    expect(await screen.findByText('The recording could not be loaded')).toBeVisible();
  });

  it('does not exist for live scenarios', async () => {
    renderApp('/simulations/duplicate-payment?view=recording');
    await heading('Duplicate Payment');
    expect(screen.queryByRole('link', { name: 'View recording' })).toBeNull();
    expect(screen.queryByText('Recorded demonstration')).toBeNull();
  });
});

describe('the end of a session', () => {
  it('leads away from a run that is going on', async () => {
    const gateway = new FakeGateway();
    gateway.simulations.result = 'PENDING_RECOVERY';
    await openAndConfirm(gateway, 'lost-response');
    await seesStatus('Pending recovery', SECONDS);
    gateway.sessions.current = null;
    await waitFor(() => expect(screen.queryByText('Pending recovery')).toBeNull(), SECONDS);
    expect(document.body).not.toHaveTextContent('Lost Payment Response');
  });
});

it('has an answer for an unknown scenario', async () => {
  renderApp('/simulations/drop-tables');
  expect(await screen.findByText('Simulation not found')).toBeVisible();
});

describe('the rules', () => {
  it('stop asking at some point', () => {
    expect(pollDelay('RUNNING', 0)).toBe(1000);
    expect(pollDelay('PENDING_RECOVERY', 30)).toBe(3000);
    expect(pollDelay('PENDING_RECOVERY', 200)).toBe(5000);
    expect(pollDelay('PENDING_RECOVERY', MAX_POLLS)).toBe(false);
    expect(pollDelay('PASSED', 0)).toBe(false);
    expect(pollDelay(undefined, 0)).toBe(false);
  });

  it('treat an unknown status neither as a success nor as an end', () => {
    expect(describeRunStatus('SOMETHING_NEW').tone).toBe('neutral');
    expect(isFinished('SOMETHING_NEW')).toBe(false);
    expect(describeRunStatus('PENDING_RECOVERY').tone).toBe('warning');
  });

  it.each([
    [840, '0.8 s'],
    [9_949, '9.9 s'],
    [9_950, '10 s'],
    [125_000, '2 min 5 s'],
  ])('show %i ms as %s', (milliseconds, text) => {
    expect(formatDuration(milliseconds)).toBe(text);
  });
});
