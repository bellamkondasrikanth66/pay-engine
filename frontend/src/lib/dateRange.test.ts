import { describe, expect, it } from 'vitest';

import {
  customRange,
  formatRange,
  presetRange,
  previousRange,
  rangeFromParams,
  rangeToParams,
} from './dateRange';
import { fromDateInput, toDateInput } from './dates';

const now = new Date(2026, 11, 30, 15, 30);
const days = ({ from, to }: { from: Date; to: Date }) => [toDateInput(from), toDateInput(to)];

describe('date ranges', () => {
  it('contains today and ends at the next midnight', () => {
    expect(days(presetRange('30d', now)!)).toEqual(['2026-12-01', '2026-12-31']);
    expect(days(presetRange('today', now)!)).toEqual(['2026-12-30', '2026-12-31']);
  });

  it('compares with the same number of days before', () => {
    expect(days(previousRange(presetRange('30d', now)!))).toEqual(['2026-11-01', '2026-12-01']);
  });

  it('counts whole days when the clocks change', () => {
    // On November 1, 2026, the day in Chicago has 25 hours.
    const { range } = customRange('2026-10-31', '2026-11-02', now);
    expect(range?.days).toBe(3);
    expect(range && previousRange(range).from.getHours()).toBe(0);
  });

  it.each([
    ['', '2026-12-01'],
    ['2026-12-05', '2026-12-01'],
    ['2027-01-05', '2027-01-06'],
    ['2020-01-01', '2026-12-01'],
    ['2026-02-30', '2026-03-01'],
  ])('refuses %j to %j', (first, last) => {
    expect(customRange(first, last, now).error).toBeTruthy();
  });

  it('survives a reload through the address', () => {
    for (const range of [presetRange('7d', now)!, customRange('2026-12-01', '2026-12-05', now).range!]) {
      const params = new URLSearchParams(rangeToParams(range));
      expect(rangeFromParams(params, now)).toEqual(range);
    }
    expect(rangeToParams(presetRange('30d', now)!)).toEqual({});
  });

  it.each(['range=forever', 'from=x&to=y', 'from=2026-12-30&to=2026-12-01'])(
    'shows the usual range for the invalid address %s',
    (address) => {
      expect(rangeFromParams(new URLSearchParams(address), now).key).toBe('30d');
    },
  );

  it('names the first and the last day', () => {
    const { from, to } = presetRange('30d', now)!;
    expect(formatRange(from, to)).toBe('Dec 1 – Dec 30');
  });

  it('knows which dates exist', () => {
    expect(fromDateInput('2024-02-29')).not.toBeNull();
    expect(fromDateInput('2026-02-29')).toBeNull();
    expect(fromDateInput('12/30/2026')).toBeNull();
  });
});
