import { describe, expect, it } from 'vitest';

import { parseExactJson } from './json';
import {
  describeChange,
  formatAxisMoney,
  formatMoney,
  fromCents,
  parseAmountInput,
  sumMoney,
  toCents,
} from './money';

describe('exact amounts', () => {
  it('keeps every digit of an amount in an answer', () => {
    const { amount, count } = parseExactJson('{"amount": 99999999999999999.99, "count": 3}') as {
      amount: string;
      count: number;
    };
    expect(amount).toBe('99999999999999999.99');
    expect(count).toBe(3);
  });

  it('keeps the trailing zeros', () => {
    expect(parseExactJson('[200.00, 0.10]')).toEqual(['200.00', '0.10']);
  });

  it('does not touch numbers in text', () => {
    expect(parseExactJson('{"description": "Invoice 10.50"}')).toEqual({ description: 'Invoice 10.50' });
  });

  it.each([
    ['0.10', 10n],
    ['-12.34', -1234n],
    ['99999999999999999.99', 9999999999999999999n],
    ['5', 500n],
  ])('converts %s to whole cents and back', (amount, cents) => {
    expect(toCents(amount)).toBe(cents);
    expect(toCents(fromCents(cents))).toBe(cents);
  });

  it('refuses to calculate with something that is not an amount', () => {
    expect(() => toCents('abc')).toThrow();
    expect(() => toCents('1.234')).toThrow();
  });

  it('adds without the errors of floating-point numbers', () => {
    expect(sumMoney(['0.10', '0.20'])).toBe('0.30');
    expect(sumMoney([])).toBe('0.00');
  });
});

describe('formatMoney', () => {
  it.each([
    ['134062.00', '$134,062.00'],
    ['0.05', '$0.05'],
    ['-2.50', '-$2.50'],
    ['99999999999999999.99', '$99,999,999,999,999,999.99'],
  ])('shows %s as %s', (amount, text) => {
    expect(formatMoney(amount)).toBe(text);
  });

  it('shortens the numbers of an axis', () => {
    expect([0, 2500, 10_000].map(formatAxisMoney)).toEqual(['$0', '$2.5k', '$10k']);
  });
});

describe('parseAmountInput', () => {
  it.each([
    ['1250', '1250.00'],
    ['1,250.5', '1250.50'],
    [' $ 12.34 ', '12.34'],
    ['.5', '0.50'],
    ['007', '7.00'],
    ['12.', '12.00'],
    ['99999999999999999.99', '99999999999999999.99'],
  ])('accepts %j', (input, amount) => {
    expect(parseAmountInput(input)).toEqual({ amount });
  });

  it.each([
    '',
    '  ',
    '0',
    '0.00',
    '-5',
    'abc',
    '1,5',
    '1.234',
    '1e3',
    '12,34.00',
    '999999999999999999',
    'Infinity',
  ])('refuses %j', (input) => {
    expect(parseAmountInput(input).error).toBeTruthy();
  });
});

describe('describeChange', () => {
  it.each([
    [14120n, 10000n, 'up', '+41.2%'],
    [9750n, 10000n, 'down', '-2.5%'],
    [10000n, 10000n, 'none', '0.0%'],
    [100_001n, 100_000n, 'none', '0.0%'],
    [30n, 1n, 'up', '+2,900.0%'],
    [0n, 5n, 'down', '-100.0%'],
  ])('compares %s with %s', (current, previous, direction, percent) => {
    expect(describeChange(current, previous)).toEqual({ direction, percent });
  });

  it('has no percentage without an earlier value', () => {
    expect(describeChange(5n, 0n)).toBeNull();
  });
});
