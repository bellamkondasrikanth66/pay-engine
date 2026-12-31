import { keepPreviousData, queryOptions } from '@tanstack/react-query';

import { getPaymentSummary, getPaymentTimeline } from '@/features/payments/api';
import { paymentKeys } from '@/features/payments/queries';
import { addDays } from '@/lib/dates';
import { type DateRange, previousRange } from '@/lib/dateRange';

/** The statistics are calculated anew for each request, so once a minute is enough. */
const REFRESH_MS = 60_000;

const key = (kind: string, range: DateRange) =>
  [...paymentKeys.statistics, kind, range.from.toISOString(), range.to.toISOString()] as const;

const timeZone = () => Intl.DateTimeFormat().resolvedOptions().timeZone;

const common = { staleTime: 30_000, refetchInterval: REFRESH_MS, placeholderData: keepPreviousData };

export const summaryQuery = (range: DateRange) =>
  queryOptions({
    queryKey: key('summary', range),
    queryFn: ({ signal }) => getPaymentSummary({ from: range.from, to: range.to }, signal),
    ...common,
  });

/**
 * The statistics of the days before the range. While the last day is not over yet, the comparison
 * ends at the same time of day. Otherwise, every morning would look like a decline.
 */
export const previousSummaryQuery = (range: DateRange) =>
  queryOptions({
    queryKey: key('previous', range),
    queryFn: ({ signal }) => {
      const reached = new Date(Math.min(Date.now(), range.to.getTime()));
      const { from } = previousRange(range);
      return getPaymentSummary({ from, to: addDays(reached, -range.days) }, signal);
    },
    ...common,
  });

/** A few days by the hour. Without earlier data as a placeholder, because that would be other days. */
export const hourlyQuery = ({ from, to }: { from: Date; to: Date }) =>
  queryOptions({
    queryKey: [...paymentKeys.statistics, 'hourly', from.toISOString(), to.toISOString()],
    queryFn: ({ signal }) => getPaymentTimeline({ from, to, interval: 'HOUR', timeZone: timeZone() }, signal),
    staleTime: common.staleTime,
    refetchInterval: REFRESH_MS,
  });

/** The range and the same number of days before it, divided into days, or into hours for one day. */
export const timelineQuery = (range: DateRange) =>
  queryOptions({
    queryKey: key('timeline', range),
    queryFn: ({ signal }) =>
      getPaymentTimeline(
        {
          from: previousRange(range).from,
          to: range.to,
          interval: range.days === 1 ? 'HOUR' : 'DAY',
          timeZone: timeZone(),
        },
        signal,
      ),
    ...common,
  });
