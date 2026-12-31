import { describe, expect, it } from 'vitest';

import type { PaymentSummary, TimelineEntry } from '@/features/payments/api';
import { PAYMENT_STATUSES, STATUS_GROUPS } from '@/features/payments/status';
import { presetRange } from '@/lib/dateRange';
import { addDays } from '@/lib/dates';

import {
  compare,
  distribute,
  formatMetric,
  formatShare,
  METRICS,
  splitTimeline,
  toChartPoints,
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
    const points = toChartPoints(net, periods, false, now);
    expect(points[0]).toEqual({
      label: 'Dec 24',
      current: 7.1,
      currentText: '$7.10',
      previousLabel: 'Dec 17',
      previous: 0.1,
      previousText: '$0.10',
    });
    expect(points.at(-1)?.label).toBe('Dec 30');
  });

  it('ends now instead of falling to zero', () => {
    const points = toChartPoints(net, splitTimeline(timeline(14), range), false, addDays(now, -2));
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
