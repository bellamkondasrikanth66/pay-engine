import { describe, expect, it } from 'vitest';

import { FakeSimulations } from '@/test/gateway/fakeSimulations';

import { readTimeline } from './timeline';

const runOf = (scenario: string, status = 'PASSED') => new FakeSimulations().add(scenario, status);

const outline = (scenario: string, status?: string) =>
  readTimeline(runOf(scenario, status)).map(({ name, entries }) => `${name} ${entries.length}`);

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

describe('the timeline', () => {
  it.each(SCENARIOS)('contains every recorded step of %s, in its order and with its time', (scenario) => {
    const run = runOf(scenario);
    const entries = readTimeline(run).flatMap((group) => group.entries);
    expect(entries.map(({ at }) => at)).toEqual([
      run.createdAt,
      ...run.steps.map(({ occurredAt }) => occurredAt),
      run.completedAt,
    ]);
    expect(entries.slice(1, -1).map(({ source }) => source)).toEqual(run.steps.map(({ source }) => source));
  });

  it('groups neighbours', () => {
    expect(outline('duplicate-payment')).toEqual([
      'Preparation 4',
      'Request processing 5',
      'Financial posting 2',
      'Verification 2',
    ]);
    expect(outline('high-value-payment')).toEqual([
      'Preparation 4',
      'Request processing 3',
      'Risk decision 2',
      'Verification 2',
    ]);
  });

  it('assigns what follows a failure to the recovery', () => {
    expect(outline('lost-response').slice(2)).toEqual([
      'Financial posting 1',
      'Recovery 2',
      'Verification 2',
    ]);
    expect(outline('service-outage').slice(2)).toEqual([
      'Recovery 3',
      'Financial posting 2',
      'Verification 2',
    ]);
  });

  it('repeats a group instead of moving a step', () => {
    expect(outline('delayed-notification').slice(-4)).toEqual([
      'Event delivery 1',
      'Verification 1',
      'Event delivery 3',
      'Verification 1',
    ]);
  });

  it('keeps a step that this version does not know', () => {
    const run = runOf('duplicate-payment');
    const step = { ...run.steps[0]!, title: 'Something new', detail: 'Of a later version' };
    const entries = readTimeline({ ...run, steps: [step] }).flatMap((group) => group.entries);
    expect(entries[1]).toMatchObject({ title: 'Something new', detail: 'Of a later version', tone: 'idle' });
  });

  it('has no end as long as there is none', () => {
    const entries = readTimeline(runOf('lost-response', 'PENDING_RECOVERY')).at(-1)!.entries;
    expect(entries.at(-1)).toMatchObject({
      title: 'Outcome unknown, awaiting confirmation',
      tone: 'pending',
    });
  });
});
