import type { PaymentSummary, TimelineEntry } from '@/features/payments/api';
import { STATUS_GROUPS, type StatusGroup } from '@/features/payments/status';
import { formatDay, formatHour } from '@/lib/dates';
import type { DateRange } from '@/lib/dateRange';
import { type Change, describeChange, formatMoney, toCents } from '@/lib/money';

export type MetricKey = 'net' | 'payments' | 'review' | 'refunded';

export type Metric = {
  key: MetricKey;
  label: string;
  isMoney: boolean;
  /** The number for a whole period, from the statistics of the payment service. */
  total: (summary: PaymentSummary) => string;
  /** The number for one day or hour. */
  part: (entry: TimelineEntry) => string;
  /** Another number of the same period, for when there is nothing to compare with. */
  detail: (summary: PaymentSummary) => string;
  /** Shown below the chart where the numbers could be misunderstood. */
  note?: string;
};

export const METRICS: readonly [Metric, ...Metric[]] = [
  {
    key: 'net',
    label: 'Net volume',
    isMoney: true,
    total: (summary) => summary.netProcessedAmount,
    part: (entry) => entry.netAmount,
    detail: ({ totalProcessedAmount, refundedPayments, completedPayments }) =>
      refundedPayments > 0
        ? `${formatMoney(totalProcessedAmount)} before refunds`
        : `From ${countOf(completedPayments, 'completed payment')}`,
  },
  {
    key: 'payments',
    label: 'Payments',
    isMoney: false,
    total: (summary) => String(summary.totalPayments),
    part: (entry) => String(entry.totalPayments),
    detail: ({ totalPayments, successRate }) =>
      successRate !== null
        ? `${formatRate(successRate)} success rate`
        : totalPayments > 0
          ? 'None finished yet'
          : 'None in this period',
  },
  {
    key: 'review',
    label: 'In review',
    isMoney: false,
    total: (summary) => String(summary.fraudReviewPayments + summary.manualReviewPayments),
    part: (entry) => String(entry.reviewPayments),
    detail: ({ totalPayments, fraudReviewPayments, manualReviewPayments }) => {
      const waiting = fraudReviewPayments + manualReviewPayments;
      return waiting > 0 ? `${formatShare(waiting, totalPayments)} of payments` : 'Nothing is waiting';
    },
    note: 'Payments that are in review now, at the time they were created.',
  },
  {
    key: 'refunded',
    label: 'Refunded',
    isMoney: true,
    total: (summary) => summary.totalRefundedAmount,
    part: (entry) => entry.refundedAmount,
    detail: ({ refundedPayments }) =>
      refundedPayments > 0 ? countOf(refundedPayments, 'refunded payment') : 'No refunds',
    note: 'Refunds count at the time of the original payment.',
  },
];

export const formatMetric = (metric: Metric, value: string) =>
  metric.isMoney ? formatMoney(value) : Number(value).toLocaleString('en-US');

const countOf = (count: number, thing: string) =>
  `${count.toLocaleString('en-US')} ${thing}${count === 1 ? '' : 's'}`;

/** Rounded down, so 100% always means that every finished payment succeeded. */
const formatRate = (percent: number) =>
  `${(Math.floor(Math.round(percent * 100) / 10) / 10).toLocaleString('en-US')}%`;

/** Exact: cents for money, and whole numbers for counts. */
const toInteger = (metric: Metric, value: string) => (metric.isMoney ? toCents(value) : BigInt(value));

/** Only for the position of a point. Every number that is shown comes from the exact text. */
const toCoordinate = (metric: Metric, value: string) =>
  metric.isMoney ? Number(toCents(value)) / 100 : Number(value);

export type Comparison =
  | ({ kind: 'change' } & Change)
  /** There were payments before, but this number was zero, so there is no percentage. */
  | { kind: 'from-zero' }
  | { kind: 'no-data' };

export function compare(metric: Metric, current: PaymentSummary, previous: PaymentSummary): Comparison {
  if (previous.totalPayments === 0) {
    return { kind: 'no-data' };
  }
  const now = toInteger(metric, metric.total(current));
  const change = describeChange(now, toInteger(metric, metric.total(previous)));
  if (change) {
    return { kind: 'change', ...change };
  }
  return now === 0n ? { kind: 'change', direction: 'none', percent: '0.0%' } : { kind: 'from-zero' };
}

export type Periods = { current: TimelineEntry[]; previous: TimelineEntry[] };

/** One request covers both periods. This separates them again. */
export function splitTimeline(timeline: readonly TimelineEntry[], range: DateRange): Periods {
  const boundary = range.from.getTime();
  return {
    current: timeline.filter((entry) => new Date(entry.start).getTime() >= boundary),
    previous: timeline.filter((entry) => new Date(entry.start).getTime() < boundary),
  };
}

export type ChartPoint = {
  label: string;
  /** Null for a time that has not come yet, so the line ends today. */
  current: number | null;
  currentText: string | null;
  previousLabel: string | null;
  previous: number | null;
  previousText: string | null;
};

export function toChartPoints(
  metric: Metric,
  periods: Periods,
  byHour: boolean,
  now = new Date(),
): ChartPoint[] {
  const label = (start: string) => (byHour ? formatHour(start) : formatDay(start, now));
  return periods.current.map((entry, index) => {
    const future = new Date(entry.start) > now;
    const before = periods.previous[index];
    const value = metric.part(entry);
    return {
      label: label(entry.start),
      current: future ? null : toCoordinate(metric, value),
      currentText: future ? null : formatMetric(metric, value),
      previousLabel: before ? label(before.start) : null,
      previous: before ? toCoordinate(metric, metric.part(before)) : null,
      previousText: before ? formatMetric(metric, metric.part(before)) : null,
    };
  });
}

/** With fewer points, a line would suggest a trend that nobody can know. */
const MIN_POINTS_WITH_DATA = 2;

const MAX_SPARKLINE_POINTS = 12;

/** The average of neighbouring days where there are more of them than the small chart can show. */
export function toSparkline(
  metric: Metric,
  entries: readonly TimelineEntry[],
  now = new Date(),
): number[] | null {
  const past = entries.filter((entry) => new Date(entry.start) <= now);
  if (past.filter((entry) => entry.totalPayments > 0).length < MIN_POINTS_WITH_DATA) {
    return null;
  }
  const perPoint = Math.ceil(past.length / MAX_SPARKLINE_POINTS);
  const points: number[] = [];
  for (let start = 0; start < past.length; start += perPoint) {
    const group = past.slice(start, start + perPoint);
    const sum = group.reduce((total, entry) => total + toCoordinate(metric, metric.part(entry)), 0);
    points.push(sum / group.length);
  }
  return points.some((point) => point !== 0) ? points : null;
}

export type StatusShare = { group: StatusGroup; count: number; percent: string };

/** Uses the counts of all payments in the period, and never those of one page. */
export function distribute(summary: PaymentSummary): StatusShare[] {
  const counts: Record<StatusGroup['key'], number> = {
    completed: summary.completedPayments,
    review: summary.fraudReviewPayments + summary.manualReviewPayments,
    declined: summary.rejectedPayments + summary.failedPayments,
    refunded: summary.refundedPayments,
    progress: summary.pendingPayments,
  };
  return (
    STATUS_GROUPS.map((group) => ({
      group,
      count: counts[group.key],
      percent: formatShare(counts[group.key], summary.totalPayments),
    }))
      // Usually, nothing is in progress for longer than a moment.
      .filter(({ group, count }) => group.key !== 'progress' || count > 0)
  );
}

export function formatShare(count: number, total: number): string {
  if (count === 0 || total === 0) {
    return '0%';
  }
  const percent = (count / total) * 100;
  if (percent < 1) {
    return '<1%';
  }
  // Never 100% while something else exists.
  return `${count < total ? Math.min(99, Math.round(percent)) : 100}%`;
}
