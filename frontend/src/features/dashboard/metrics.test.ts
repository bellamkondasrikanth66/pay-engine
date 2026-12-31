import { describe, expect, it } from 'vitest';

import type { PaymentSummary, TimelineEntry } from '@/features/payments/api';
import { PAYMENT_STATUSES, STATUS_GROUPS } from '@/features/payments/status';
import { presetRange } from '@/lib/dateRange';
import { chooseTicks } from '@/components/charts/ticks';
import { addDays } from '@/lib/dates';

import {
  compare,
  distribute,
  findActiveDays,
  formatMetric,
  formatShare,
  METRICS,
  splitTimeline,
  suggestInterval,
  toChartPoints,
  toHourlyPoints,
  toSparkline,
} from './metrics';

const summary = (changes: Partial<PaymentSummary> = {}): PaymentSummary => ({
  totalPayments: 218,
  completedPayments: 192,
  refundedPayments: 9,
  rejectedPayments: 5,
  failedPayments: 2,
  pendingPayments: 0,
  manualReviewPayments: 1,
  fraudReviewPayments: 9,
  totalProcessedAmount: '140041.00',
  totalRefundedAmount: '5979.00',
  netProcessedAmount: '134062.00',
  currency: 'USD',
  successRate: 95,
  ...changes,
});

const now = new Date(2026, 11, 30, 15, 30);
const range = presetRange('7d', now)!;
const timeline = (days: number, total = 1): TimelineEntry[] =>
  Array.from({ length: days }, (_, index) => ({
    start: addDays(range.from, index - 7).toISOString(),
    totalPayments: total,
    reviewPayments: 0,
    processedAmount: '0.00',
    refundedAmount: '0.00',
    netAmount: `${index}.10`,
  }));

const [net, payments, review, refunded] = METRICS;

describe('key figures', () => {
  it('shows what the service has calculated for the whole period', () => {
    expect(METRICS.map((metric) => formatMetric(metric, metric.total(summary())))).toEqual([
      '$134,062.00',
      '218',
      '10',
      '$5,979.00',
    ]);
  });

  it('compares with the period before', () => {
    const before = summary({ totalPayments: 161, netProcessedAmount: '94944.76' });
    expect(compare(net, summary(), before)).toEqual({ kind: 'change', direction: 'up', percent: '+41.2%' });
    expect(compare(payments!, summary(), before)).toMatchObject({ percent: '+35.4%' });
  });

  it('has something else to say if there is nothing to compare with', () => {
    const details = (changes: Partial<PaymentSummary> = {}) =>
      METRICS.map((metric) => metric.detail(summary(changes)));
    expect(details()).toEqual([
      '$140,041.00 before refunds',
      '95% success rate',
      '5% of payments',
      '9 refunded payments',
    ]);
    expect(
      details({ refundedPayments: 0, completedPayments: 1, fraudReviewPayments: 0, manualReviewPayments: 0 }),
    ).toEqual(['From 1 completed payment', '95% success rate', 'Nothing is waiting', 'No refunds']);
    // Never rounded up to 100%, and no percentage if nothing has finished.
    expect(details({ successRate: 99.98 })[1]).toBe('99.9% success rate');
    expect(details({ successRate: 64.1 })[1]).toBe('64.1% success rate');
    expect(details({ successRate: null })[1]).toBe('None finished yet');
    expect(details({ successRate: null, totalPayments: 0 })[1]).toBe('None in this period');
  });

  it('never invents a percentage', () => {
    const nothing = summary({ totalPayments: 0, netProcessedAmount: '0.00', totalRefundedAmount: '0.00' });
    expect(compare(net, summary(), nothing)).toEqual({ kind: 'no-data' });
    expect(compare(refunded!, summary(), summary({ totalRefundedAmount: '0.00' }))).toEqual({
      kind: 'from-zero',
    });
    const none = summary({ totalRefundedAmount: '0.00' });
    expect(compare(refunded!, none, none)).toMatchObject({ direction: 'none', percent: '0.0%' });
  });
});

describe('the chart', () => {
  it('puts each day beside the day in the period before', () => {
    const periods = splitTimeline(timeline(14), range);
    expect([periods.previous.length, periods.current.length]).toEqual([7, 7]);
    const points = toChartPoints(net, periods, 'day', now);
    expect(points[0]).toEqual({
      label: 'Dec 24',
      axisLabel: 'Dec 24',
      current: 7.1,
      currentText: '$7.10',
      previousLabel: 'Dec 17',
      previous: 0.1,
      previousText: '$0.10',
    });
    expect(points.at(-1)?.label).toBe('Dec 30');
  });

  it('ends now instead of falling to zero', () => {
    const points = toChartPoints(net, splitTimeline(timeline(14), range), 'day', addDays(now, -2));
    expect(points.map((point) => point.current === null)).toEqual([
      false,
      false,
      false,
      false,
      false,
      true,
      true,
    ]);
  });

  it('leaves out a period before without payments', () => {
    const { current, previous } = splitTimeline(timeline(14), range);
    const nothing = previous.map((entry) => ({ ...entry, totalPayments: 0 }));
    const points = toChartPoints(net, { current, previous: nothing }, 'day', now);
    expect(points.every((point) => point.previous === null && point.previousText === null)).toBe(true);
    expect(points[0]?.currentText).toBe('$7.10');
  });

  it('shows a trend only if there is one', () => {
    expect(toSparkline(payments!, timeline(14, 0), now)).toBeNull();
    expect(toSparkline(review!, timeline(14), now)).toBeNull();
    expect(toSparkline(payments!, timeline(1), now)).toBeNull();
    expect(toSparkline(payments!, timeline(7, 3), now)).toEqual([3, 3, 3, 3, 3, 3, 3]);
  });

  it('uses averages, so an incomplete group at the end does not look like a decline', () => {
    expect(toSparkline(payments!, timeline(13, 4), now)).toEqual([4, 4, 4, 4, 4, 4, 4]);
  });
});

describe('a period with only a few days', () => {
  const month = presetRange('30d', now)!;
  /** Payments on the days that are this long ago */
  const withPayments = (...daysAgo: number[]) => {
    const today = addDays(month.to, -1).getTime();
    const days = daysAgo.map((ago) => addDays(new Date(today), -ago).getTime());
    const entries = Array.from({ length: 60 }, (_, index) => ({
      ...timeline(1)[0]!,
      start: addDays(month.from, index - 30).toISOString(),
    }));
    return splitTimeline(
      entries.map((entry) => ({
        ...entry,
        totalPayments: days.includes(new Date(entry.start).getTime()) ? 2 : 0,
      })),
      month,
    );
  };

  it('is shown by the hour, from the first to the last payment', () => {
    const periods = withPayments(3, 2);
    const active = findActiveDays(periods, month);
    expect(active).toEqual({ from: new Date(2026, 11, 27), to: new Date(2026, 11, 29), days: 2 });
    expect(suggestInterval(periods, active)).toBe('hour');
  });

  it.each([
    ['more days', [5, 0], 'day', 6],
    ['something to compare with', [1, 0, 40], 'day', 2],
  ] as const)('stays at days with %s, and hours can be chosen', (_, days, interval, length) => {
    const periods = withPayments(...days);
    const active = findActiveDays(periods, month);
    expect(active?.days).toBe(length);
    expect(suggestInterval(periods, active)).toBe(interval);
  });

  it('has no hours for too many days, without payments, or for a single day', () => {
    expect(findActiveDays(withPayments(7, 0), month)).toBeNull();
    expect(findActiveDays(withPayments(), month)).toBeNull();
    expect(findActiveDays(withPayments(0), presetRange('today', now)!)).toBeNull();
  });

  it('names the days and their noon, and invents no hour that has not come', () => {
    const hours = Array.from({ length: 48 }, (_, hour) => ({
      ...timeline(1)[0]!,
      start: new Date(2026, 11, 29, hour).toISOString(),
      netAmount: hour === 14 ? '12.50' : '0.00',
    }));
    const points = toHourlyPoints(net, hours, now);
    expect(points[14]).toMatchObject({ label: 'Dec 29, 2 PM', current: 12.5, currentText: '$12.50' });
    expect(chooseTicks(points, 7).map((index) => points[index]?.axisLabel)).toEqual([
      'Dec 29',
      '12 PM',
      'Dec 30',
      '12 PM',
    ]);
    expect(points.filter(({ current }) => current === null)).toHaveLength(8);
    expect(points.every(({ previous }) => previous === null)).toBe(true);
  });
});

describe('the distribution of the statuses', () => {
  it('counts every payment exactly once', () => {
    const shares = distribute(summary({ totalPayments: 221, pendingPayments: 3 }));
    expect(shares.map(({ group, count }) => [group.label, count])).toEqual([
      ['Completed', 192],
      ['In review', 10],
      ['Declined', 7],
      ['Refunded', 9],
      ['In progress', 3],
    ]);
    expect(shares.reduce((sum, { count }) => sum + count, 0)).toBe(221);
  });

  it('assigns every status to exactly one group', () => {
    expect(STATUS_GROUPS.flatMap(({ statuses }) => [...statuses]).sort()).toEqual(
      [...PAYMENT_STATUSES].sort(),
    );
  });

  it('hides "In progress" while nothing is', () => {
    expect(distribute(summary()).map(({ percent }) => percent)).toEqual(['88%', '5%', '3%', '4%']);
  });

  it.each([
    [0, 10, '0%'],
    [1, 1000, '<1%'],
    [999, 1000, '99%'],
    [10, 10, '100%'],
    [0, 0, '0%'],
  ])('describes %s of %s as %s', (count, total, text) => {
    expect(formatShare(count, total)).toBe(text);
  });
});
