import { describe, expect, it } from 'vitest';

import { niceAxis, pickTicks } from './ticks';

describe('niceAxis', () => {
  it.each([
    [8150, [0, 2500, 5000, 7500, 10_000]],
    [10_000, [0, 2500, 5000, 7500, 10_000]],
    [10_001, [0, 5000, 10_000, 15_000, 20_000]],
    [0.03, [0, 0.01, 0.02, 0.03, 0.04]],
  ])('ends at a round number that is not below %s', (highest, axis) => {
    niceAxis(highest).forEach((value, index) => expect(value).toBeCloseTo(axis[index]!, 10));
  });

  it.each([0, 1, 9, 10, 37, 218])('uses whole numbers to count %s payments', (highest) => {
    const axis = niceAxis(highest, true);
    expect(axis.every(Number.isInteger)).toBe(true);
    expect(axis.at(-1)).toBeGreaterThanOrEqual(highest);
  });
});

describe('pickTicks', () => {
  it('always includes the first and the last position', () => {
    expect(pickTicks(30, 7)).toEqual([0, 5, 10, 15, 19, 24, 29]);
    expect(pickTicks(3, 7)).toEqual([0, 1, 2]);
    expect(pickTicks(0, 7)).toEqual([]);
  });
});
