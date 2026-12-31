import { keepPreviousData, queryOptions } from '@tanstack/react-query';

import { type AlertFilters, getFraudSummary, searchAlerts } from './api';

export const fraudSummaryQuery = ({ from, to }: { from: Date; to: Date }) =>
  queryOptions({
    queryKey: ['fraud', 'summary', { from, to }],
    queryFn: ({ signal }) => getFraudSummary({ from, to }, signal),
    placeholderData: keepPreviousData,
  });

export const alertsQuery = (filters: AlertFilters) =>
  queryOptions({
    queryKey: ['fraud', 'alerts', filters],
    queryFn: ({ signal }) => searchAlerts(filters, signal),
    placeholderData: keepPreviousData,
  });
