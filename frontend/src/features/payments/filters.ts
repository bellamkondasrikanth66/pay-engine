import { addDays, fromDateInput, toDateInput } from '@/lib/dates';
import { parseAmountInput } from '@/lib/money';
import { readPage } from '@/lib/pages';

import { PAYMENT_STATUSES } from './status';

/** The filters of the payment list as they are in the address of the page. Empty text means none. */
export type PaymentListFilters = {
  search: string;
  statuses: string[];
  account: string;
  /** First and last day, both included, such as "2026-12-30" */
  from: string;
  to: string;
  min: string;
  max: string;
  page: number;
};

const NAMES = {
  search: 'q',
  statuses: 'status',
  account: 'account',
  from: 'from',
  to: 'to',
  min: 'min',
  max: 'max',
};

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;

/** Ignores everything invalid, because anybody can edit an address. */
export function readFilters(params: URLSearchParams): PaymentListFilters {
  const text = (name: string) => params.get(name) ?? '';
  const amount = (name: string) => parseAmountInput(text(name)).amount ?? '';
  const day = (name: string) => (fromDateInput(text(name)) ? text(name) : '');
  const statuses = text(NAMES.statuses).split(',');
  return {
    search: text(NAMES.search).slice(0, 100),
    statuses: PAYMENT_STATUSES.filter((status) => statuses.includes(status)),
    account: UUID.test(text(NAMES.account)) ? text(NAMES.account) : '',
    from: day(NAMES.from),
    to: day(NAMES.to),
    min: amount(NAMES.min),
    max: amount(NAMES.max),
    page: readPage(params),
  };
}

export function writeFilters(filters: Partial<PaymentListFilters>): URLSearchParams {
  const params = new URLSearchParams();
  for (const [key, name] of Object.entries(NAMES)) {
    const value = filters[key as keyof typeof NAMES];
    const text = Array.isArray(value) ? value.join(',') : value;
    if (text) {
      params.set(name, text);
    }
  }
  if (filters.page) {
    params.set('page', String(filters.page + 1));
  }
  return params;
}

/** The filters that the service can apply directly. The search needs a look at the accounts first. */
export function toQuery(filters: PaymentListFilters) {
  const lastDay = fromDateInput(filters.to);
  return {
    status: filters.statuses,
    from: fromDateInput(filters.from) ?? undefined,
    to: lastDay ? addDays(lastDay, 1) : undefined,
    minAmount: filters.min || undefined,
    maxAmount: filters.max || undefined,
  };
}

export const countFilters = (filters: PaymentListFilters) =>
  [
    filters.search,
    filters.statuses.length > 0,
    filters.account,
    filters.from || filters.to,
    filters.min || filters.max,
  ].filter(Boolean).length;

/** A link to the payment list with some filters set. */
export function paymentsPath(options: {
  statuses?: readonly string[];
  account?: string;
  from?: Date;
  /** The beginning of the first day that no longer belongs to the period */
  to?: Date;
}): string {
  const params = writeFilters({
    statuses: [...(options.statuses ?? [])],
    account: options.account,
    from: options.from && toDateInput(options.from),
    to: options.to && toDateInput(addDays(options.to, -1)),
  });
  const text = params.toString();
  return `/payments${text && `?${text}`}`;
}
