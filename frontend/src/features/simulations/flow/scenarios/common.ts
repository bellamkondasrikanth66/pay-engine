import { formatMoney, toCents } from '@/lib/money';

import type { Run } from '../../api';
import { balanceEffect } from '../../evidence/findings';
import { quantity } from '../../evidence/wording';
import { ICONS } from '../icons';
import type { FlowNode, FlowTone } from '../model';

/** The requests that start together, from top to bottom or next to each other. */
export const fiveRequests = (expected: string): FlowNode[] =>
  Array.from({ length: 5 }, (_, index) => ({
    id: `request${index + 1}`,
    label: String(index + 1),
    icon: ICONS.request,
    expected,
    small: true,
    wide: [0, index * 0.34],
    narrow: [index, 0],
  }));

export const FIVE = [1, 2, 3, 4, 5];

/** The same change for each of the five requests. */
export const forEachRequest = <T>(
  value: (number: number) => T,
  id = (number: number) => `request${number}`,
) => Object.fromEntries(FIVE.map((number) => [id(number), value(number)]));

export const firstAmount = ({ evidence: { payments } }: Run): string =>
  payments[0] ? formatMoney(payments[0].amount) : '';

/** One transfer more than allowed would be a mistake, and has to look like one. */
export const countTransfers = (count: number, allowed = 1): [FlowTone, string] => [
  count > allowed ? 'rejected' : 'done',
  `${quantityOf(count, 'transfer')} posted`,
];

export const quantityOf = (count: number, noun: string) => {
  const text = quantity(count, noun);
  return text.charAt(0).toUpperCase() + text.slice(1);
};

/** What the receiving account has at the end, compared with the beginning. */
export function received(run: Run): [FlowTone, string] {
  const effect = balanceEffect(run);
  if (!effect) {
    return ['idle', ''];
  }
  return toCents(effect.destination) === 0n
    ? ['idle', `Unchanged, ${formatMoney(effect.last.destination)}`]
    : ['done', `${formatMoney(effect.destination)} received`];
}
