import { screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { FakeGateway } from '@/test/gateway/fakeGateway';
import { FakeSimulations } from '@/test/gateway/fakeSimulations';
import { renderApp } from '@/test/render';

import { arrange } from './geometry';
import { expectedFrame, linkId, readFrames } from './model';
import { flowOf } from './scenarios';

/** What each diagram has to show at the end, as the tone and the text of its most important parts. */
const RESULTS: Record<string, Record<string, [tone: string, note: string]>> = {
  'duplicate-payment': {
    request1: ['repeated', 'Duplicate'],
    request2: ['done', 'New payment'],
    key: ['done', 'Four duplicates recognized'],
    payment: ['done', 'One payment completed'],
    ledger: ['done', 'One transfer posted'],
    account: ['done', '$100.00 received'],
  },
  'concurrent-payments': {
    request1: ['rejected', 'Rejected'],
    request4: ['done', 'Completed'],
    wallet: ['done', '$50.00 remaining'],
    ledger: ['done', 'Two transfers posted'],
    completed: ['done', 'Two payments completed'],
    rejected: ['rejected', 'Three payments rejected'],
  },
  'insufficient-balance': {
    request: ['done', '$500.00 requested'],
    checks: ['done', 'Passed'],
    ledger: ['rejected', 'Only $100.00 available'],
    account: ['idle', 'Unchanged, $0.00'],
  },
  'high-value-payment': {
    account: ['done', 'Accounts validated'],
    fraud: ['pending', 'Review required'],
    review: ['pending', 'Payment held for review'],
    ledger: ['idle', 'No transfer posted'],
  },
  'fraudulent-payment': {
    fraud: ['rejected', 'Payment refused'],
    declined: ['rejected', 'No money moved'],
    ledger: ['idle', 'No transfer posted'],
  },
  'lost-response': {
    payment: ['done', 'Outcome confirmed'],
    ledger: ['done', 'Exactly one transfer'],
    recovery: ['done', 'Finished after 3.1 s'],
    lookup: ['done', 'Existing transfer found'],
    completed: ['done', 'Payment completed'],
  },
  'service-outage': {
    retry: ['done', 'One retry needed'],
    ledger: ['done', 'One transfer posted'],
    completed: ['done', 'Payment completed'],
  },
  'delayed-notification': {
    completed: ['done', 'After 0.1 s'],
    outbox: ['done', 'Published after 5.3 s'],
    kafka: ['done', 'Event confirmed'],
    notification: ['done', 'Notified 5.3 s after the payment'],
  },
  'payment-refund': {
    source: ['done', '$500.00, restored'],
    destination: ['done', '$0.00, restored'],
    transfer: ['done', '$200.00 posted'],
    reversal: ['refunded', '$200.00 returned'],
  },
  'financial-integrity': {
    entries: ['done', ''],
    workspace: ['done', '9 of 9 checks passed'],
    simulations: ['done', '9 of 9 checks passed'],
  },
};

const SCENARIOS = Object.keys(RESULTS);

const runOf = (scenario: string, status = 'PASSED') => new FakeSimulations().add(scenario, status);

describe.each(SCENARIOS)('the diagram of %s', (scenario) => {
  const flow = flowOf(scenario)!;

  it('shows the result that the evidence proves', () => {
    const last = readFrames(flow, runOf(scenario)).at(-1)!;
    for (const [id, [tone, note]] of Object.entries(RESULTS[scenario]!)) {
      expect(last.nodes[id], id).toEqual({ tone, note });
    }
  });

  it('has no moment that was not recorded, and keeps the recorded order and times', () => {
    const run = runOf(scenario);
    const recorded = [...run.steps.map(({ occurredAt }) => occurredAt), run.completedAt];
    const shown = readFrames(flow, run).map(({ at }) => at);
    let position = -1;
    for (const at of shown) {
      const next = recorded.indexOf(at, position + 1);
      expect(next, at).toBeGreaterThan(position);
      position = next;
    }
    expect(shown.length).toBeGreaterThan(3);
  });

  it('only changes nodes and links that exist', () => {
    const known = new Set([...flow.nodes.map(({ id }) => id), ...flow.links.map(linkId)]);
    for (const status of ['PASSED', 'FAILED', 'INCONCLUSIVE', 'RUNNING', 'PENDING_RECOVERY']) {
      for (const { changed } of readFrames(flow, runOf(scenario, status))) {
        expect([...changed].filter((id) => !known.has(id))).toEqual([]);
      }
    }
  });

  it('shows no result before there is one', () => {
    const tones = Object.values(expectedFrame(flow).nodes).map(({ tone }) => tone);
    expect(new Set(tones)).toEqual(new Set(['idle']));
    expect(readFrames(flow, runOf(scenario, 'PREPARING'))).toEqual([]);
  });

  it.each([254, 290, 358, 672, 928, 1330])('fits into %i pixels without overlaps', (width) => {
    const { boxes, height, lineOf, narrow } = arrange(flow, width);
    const areas = Object.values(boxes).map(({ x, y, halfWidth, halfHeight, textHeight }) => ({
      left: x - halfWidth,
      right: x + halfWidth,
      top: y - halfHeight,
      bottom: y + halfHeight + textHeight,
    }));
    for (const [index, area] of areas.entries()) {
      expect(area.left).toBeGreaterThanOrEqual(0);
      expect(area.right).toBeLessThanOrEqual(width);
      expect(area.top).toBeGreaterThanOrEqual(0);
      expect(area.bottom).toBeLessThanOrEqual(height);
      for (const other of areas.slice(index + 1)) {
        const apart =
          area.right <= other.left ||
          other.right <= area.left ||
          area.bottom <= other.top ||
          other.bottom <= area.top;
        expect(apart).toBe(true);
      }
    }
    expect(narrow).toBe(width < 620);
    for (const link of flow.links) {
      expect(lineOf(link)?.path, linkId(link)).toMatch(/^M [\d.-]+/);
      expect(lineOf(link)?.path).not.toContain('NaN');
    }
  });

  it('is drawn on the page, with a text for everybody who cannot see it', async () => {
    const gateway = new FakeGateway();
    const { id } = gateway.simulations.add(scenario);
    renderApp(`/simulations/${scenario}?run=${id}`, gateway);
    const card = await screen.findByRole('region', { name: 'Transaction flow' });
    const diagram = within(card).getByRole('img', { name: /^Diagram of the transaction flow/ });
    for (const note of Object.values(RESULTS[scenario]!).flatMap(([, text]) => text || [])) {
      expect(diagram).toHaveTextContent(note);
    }
    const steps = within(card).getByRole('list', { name: 'Steps of the diagram' });
    expect(steps).toHaveTextContent('Simulation passed');
  });
});

describe('a diagram', () => {
  it('shows a mistake as a mistake', () => {
    const last = readFrames(flowOf('duplicate-payment')!, runOf('duplicate-payment', 'FAILED')).at(-1)!;
    expect(last.nodes.ledger).toEqual({ tone: 'rejected', note: 'Two transfers posted' });
    expect(last.title).toBe('Simulation failed');
  });

  it('is called expected before the first run', async () => {
    renderApp('/simulations/duplicate-payment');
    const card = await screen.findByRole('region', { name: 'Expected flow' });
    expect(card).toHaveTextContent('Nothing has been executed yet');
    expect(within(card).queryByText(/Done/)).toBeNull();
    expect(screen.queryByRole('region', { name: 'Transaction flow' })).toBeNull();
  });

  it('marks what is only a concept', async () => {
    const gateway = new FakeGateway();
    const { id } = gateway.simulations.add('concurrent-payments');
    renderApp(`/simulations/concurrent-payments?run=${id}`, gateway);
    const card = await screen.findByRole('region', { name: 'Transaction flow' });
    expect(card).toHaveTextContent(/Dashed tile: concept.*got the lock first is not recorded/);
  });

  it('leaves the outcome open as long as it is unknown', () => {
    const last = readFrames(flowOf('lost-response')!, runOf('lost-response', 'PENDING_RECOVERY')).at(-1)!;
    expect(last.title).toBe('Outcome unknown, awaiting confirmation');
    expect(last.nodes.ledger?.note).toBe('One transfer posted');
    expect(last.nodes.payment).toEqual({ tone: 'pending', note: 'Outcome unknown' });
    expect(last.nodes.completed).toEqual({ tone: 'pending', note: 'Pending confirmation' });
    expect(last.nodes.lookup).toBeUndefined();
    expect(last.links['ledger>payment']).toEqual({ tone: 'rejected', label: 'Response lost' });
  });

  it('compares the funds only if the payment was too large', async () => {
    const gateway = new FakeGateway();
    const { id } = gateway.simulations.add('insufficient-balance');
    renderApp(`/simulations/insufficient-balance?run=${id}`, gateway);
    const funds = await screen.findByLabelText('Available and requested funds');
    expect(funds).toHaveTextContent('Available balance$100.00Requested amount$500.00Shortfall$400.00');
  });
});
