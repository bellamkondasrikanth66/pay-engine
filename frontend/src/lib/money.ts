/**
 * Amounts travel through the application as text such as "134062.00". Where something has to be
 * calculated or compared, it is done with whole cents.
 */
const AMOUNT = /^(-?)(\d+)(?:\.(\d{1,2}))?$/;

const MAX_INTEGER_DIGITS = 17;

const usd = new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD' });

const compactUsd = new Intl.NumberFormat('en-US', {
  style: 'currency',
  currency: 'USD',
  notation: 'compact',
  minimumFractionDigits: 0,
  maximumFractionDigits: 1,
});

export function toCents(amount: string): bigint {
  const match = AMOUNT.exec(amount);
  if (!match) {
    throw new Error(`Not an amount: ${amount}`);
  }
  const [, sign, whole = '0', fraction = ''] = match;
  const cents = BigInt(whole) * 100n + BigInt(fraction.padEnd(2, '0'));
  return sign ? -cents : cents;
}

export function fromCents(cents: bigint): string {
  const digits = (cents < 0n ? -cents : cents).toString().padStart(3, '0');
  return `${cents < 0n ? '-' : ''}${digits.slice(0, -2)}.${digits.slice(-2)}`;
}

/** Formats the text directly. Intl accepts decimal text of any length without rounding it first. */
export function formatMoney(amount: string): string {
  return usd.format(amount as `${number}`);
}

export function sumMoney(amounts: readonly string[]): string {
  return fromCents(amounts.reduce((sum, amount) => sum + toCents(amount), 0n));
}

/** For the axis of a chart. The position of a point needs no exact cents. */
export function formatAxisMoney(dollars: number): string {
  return compactUsd.format(dollars).replace('K', 'k');
}

export type AmountInput = { amount: string; error?: undefined } | { amount?: undefined; error: string };

/** Checks what a person has typed and returns the exact text to send, such as "1250.50". */
export function parseAmountInput(input: string): AmountInput {
  const text = input.trim().replace(/^\$\s*/, '');
  if (text === '') {
    return { error: 'Enter an amount.' };
  }
  if (text.startsWith('-')) {
    return { error: 'Enter an amount greater than zero.' };
  }
  // Commas are accepted only where they separate thousands, so "1,5" is not read as 15.
  const plain = /^\d{1,3}(,\d{3})+(\.\d*)?$/.test(text) ? text.replaceAll(',', '') : text;
  if (!/^(\d+\.?\d*|\.\d+)$/.test(plain)) {
    return { error: 'Enter an amount in dollars, such as 1,250.00.' };
  }
  const [whole = '', fraction = ''] = plain.split('.');
  if (fraction.length > 2) {
    return { error: 'Use at most two decimal places.' };
  }
  const digits = whole.replace(/^0+(?=\d)/, '') || '0';
  if (digits.length > MAX_INTEGER_DIGITS) {
    return { error: 'This amount is too large.' };
  }
  const amount = `${digits}.${fraction.padEnd(2, '0')}`;
  return toCents(amount) === 0n ? { error: 'Enter an amount greater than zero.' } : { amount };
}

export type Change = { direction: 'up' | 'down' | 'none'; percent: string };

/** The difference to an earlier value, or null if there is nothing to compare with. */
export function describeChange(current: bigint, previous: bigint): Change | null {
  if (previous === 0n) {
    return null;
  }
  const size = previous < 0n ? -previous : previous;
  const difference = current - previous;
  const magnitude = difference < 0n ? -difference : difference;
  // Tenths of a percent, rounded half up.
  const tenths = (magnitude * 2000n + size) / (size * 2n);
  const direction = tenths === 0n ? 'none' : difference > 0n ? 'up' : 'down';
  const sign = direction === 'none' ? '' : direction === 'up' ? '+' : '-';
  return { direction, percent: `${sign}${(tenths / 10n).toLocaleString('en-US')}.${tenths % 10n}%` };
}
