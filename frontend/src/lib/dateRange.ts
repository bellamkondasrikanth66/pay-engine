import { addDays, formatDay, fromDateInput, startOfDay, toDateInput } from './dates';

export const PRESETS = [
  { key: 'today', label: 'Today', days: 1 },
  { key: '7d', label: 'Last 7 days', days: 7 },
  { key: '30d', label: 'Last 30 days', days: 30 },
  { key: '90d', label: 'Last 90 days', days: 90 },
] as const;

export const DEFAULT_PRESET = '30d';

/** The payment service divides at most 750 days, and a comparison needs twice the range. */
export const MAX_CUSTOM_DAYS = 366;

/** Whole days in the time zone of the browser. "to" is the beginning of the first day after it. */
export type DateRange = {
  key: string;
  label: string;
  days: number;
  from: Date;
  to: Date;
};

export function presetRange(key: string, now = new Date()): DateRange | null {
  const preset = PRESETS.find((candidate) => candidate.key === key);
  if (!preset) {
    return null;
  }
  const to = addDays(startOfDay(now), 1);
  return { key: preset.key, label: preset.label, days: preset.days, from: addDays(to, -preset.days), to };
}

export type CustomRange = { range: DateRange; error?: undefined } | { range?: undefined; error: string };

/** @param last is the last day that belongs to the range */
export function customRange(first: string, last: string, now = new Date()): CustomRange {
  const from = fromDateInput(first);
  const lastDay = fromDateInput(last);
  if (!from || !lastDay) {
    return { error: 'Choose a start and an end date.' };
  }
  if (lastDay < from) {
    return { error: 'The end date must not be before the start date.' };
  }
  if (from > now) {
    return { error: 'The start date must not be in the future.' };
  }
  const to = addDays(lastDay, 1);
  // Rounded, because a change to daylight saving time makes one day longer or shorter.
  const days = Math.round((to.getTime() - from.getTime()) / 86_400_000);
  if (days > MAX_CUSTOM_DAYS) {
    return { error: `Choose at most ${MAX_CUSTOM_DAYS} days.` };
  }
  return { range: { key: 'custom', label: formatRange(from, to), days, from, to } };
}

/** Reads the range from the address of a page. Anything invalid means the usual range. */
export function rangeFromParams(params: URLSearchParams, now = new Date()): DateRange {
  const custom = customRange(params.get('from') ?? '', params.get('to') ?? '', now);
  const range = custom.range ?? presetRange(params.get('range') ?? DEFAULT_PRESET, now);
  return range ?? (presetRange(DEFAULT_PRESET, now) as DateRange);
}

export function rangeToParams(range: DateRange): Record<string, string> {
  if (range.key === 'custom') {
    return { from: toDateInput(range.from), to: toDateInput(addDays(range.to, -1)) };
  }
  return range.key === DEFAULT_PRESET ? {} : { range: range.key };
}

/** The same number of days directly before the range. */
export function previousRange(range: DateRange): { from: Date; to: Date } {
  return { from: addDays(range.from, -range.days), to: range.from };
}

/** "Dec 1 – Dec 30" */
export function formatRange(from: Date, to: Date): string {
  const last = addDays(to, -1);
  return toDateInput(from) === toDateInput(last)
    ? formatDay(from)
    : `${formatDay(from)} – ${formatDay(last)}`;
}
