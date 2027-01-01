import { formatMoney } from '@/lib/money';

import { balanceEffect } from '../../evidence/findings';
import { ICONS } from '../icons';
import type { Flow, FlowTone } from '../model';
import { countTransfers, fiveRequests, forEachRequest, quantityOf, received } from './common';

/** Five requests come together at one key, and one payment leaves it. */
export const duplicatePayment: Flow = {
  columns: { wide: 5, narrow: 5 },
  nodes: [
    ...fiveRequests('Same key'),
    {
      id: 'key',
      label: 'Idempotency key',
      icon: ICONS.key,
      expected: 'One key for all five requests',
      wide: [1, 0.68],
      narrow: [0, 1.2],
    },
    {
      id: 'payment',
      label: 'Payment Service',
      icon: ICONS.payment,
      expected: 'Stores one payment',
      wide: [2, 0.68],
      narrow: [0, 2.2],
    },
    {
      id: 'ledger',
      label: 'Ledger Service',
      icon: ICONS.ledger,
      expected: 'Posts one transfer',
      wide: [3, 0.68],
      narrow: [0, 3.2],
    },
    {
      id: 'account',
      label: 'Receiving account',
      icon: ICONS.account,
      expected: 'Gets the amount once',
      wide: [4, 0.68],
      narrow: [0, 4.2],
    },
  ],
  links: [
    ...[1, 2, 3, 4, 5].map((number) => ({ from: `request${number}`, to: 'key' })),
    { from: 'key', to: 'payment' },
    { from: 'payment', to: 'ledger' },
    { from: 'ledger', to: 'account' },
  ],
  outcome:
    'All five requests carried the same idempotency key. One of them created the payment, and the others received that existing payment as their answer.',
  react: {
    REQUESTED: () => ({
      nodes: { ...forEachRequest(() => ['working', 'Sent']), key: ['working', 'Same key in each request'] },
      links: forEachRequest(
        () => 'working',
        (number) => `request${number}>key`,
      ),
    }),
    DUPLICATES_RECOGNIZED: ({ run }) => {
      const isDuplicate = (number: number) =>
        run.evidence.requests.find((request) => request.number === number)?.duplicate ?? true;
      const duplicates = run.evidence.requests.filter(({ duplicate }) => duplicate).length;
      return {
        nodes: {
          ...forEachRequest((number) =>
            isDuplicate(number) ? ['repeated', 'Duplicate'] : ['done', 'New payment'],
          ),
          key: ['done', `${quantityOf(duplicates, 'duplicate')} recognized`],
        },
        links: forEachRequest(
          (number) => (isDuplicate(number) ? 'repeated' : 'done'),
          (number) => `request${number}>key`,
        ),
      };
    },
    STORED: () => ({
      nodes: { payment: ['working', 'One payment stored'] },
      links: { 'key>payment': 'done' },
    }),
    CHECKS_PASSED: () => ({
      nodes: { payment: ['working', 'Checks passed'] },
      links: { 'payment>ledger': 'working' },
    }),
    TRANSFER: ({ seen }) => ({
      nodes: { ledger: countTransfers(seen('TRANSFER')) },
      links: { 'payment>ledger': 'done' },
    }),
    COMPLETED: () => ({ nodes: { payment: ['done', 'One payment completed'] } }),
    BALANCES_AFTER: ({ run }) => ({
      nodes: { account: received(run) },
      links: { 'ledger>account': 'done' },
    }),
  },
};

/** Ends at the ledger, because the account holds less than the payment needs. */
export const insufficientBalance: Flow = {
  columns: { wide: 5, narrow: 1 },
  nodes: [
    {
      id: 'request',
      label: 'Payment request',
      icon: ICONS.request,
      expected: 'More than the account holds',
      wide: [0, 0],
      narrow: [0, 0],
    },
    {
      id: 'payment',
      label: 'Payment Service',
      icon: ICONS.payment,
      expected: 'Stores the payment',
      wide: [1, 0],
      narrow: [0, 1],
    },
    {
      id: 'checks',
      label: 'Account and fraud checks',
      icon: ICONS.fraud,
      expected: 'No objection',
      wide: [2, 0],
      narrow: [0, 2],
    },
    {
      id: 'ledger',
      label: 'Ledger balance check',
      icon: ICONS.ledger,
      expected: 'Refuses the transfer',
      wide: [3, 0],
      narrow: [0, 3],
    },
    {
      id: 'account',
      label: 'Receiving account',
      icon: ICONS.account,
      expected: 'Gets nothing',
      wide: [4, 0],
      narrow: [0, 4],
    },
  ],
  links: [
    { from: 'request', to: 'payment' },
    { from: 'payment', to: 'checks' },
    { from: 'checks', to: 'ledger' },
    { from: 'ledger', to: 'account', dashed: true },
  ],
  outcome:
    'The ledger checks the balance in the same transaction that would move the money. The balance was too low, so nothing was written and both balances stayed as they were.',
  react: {
    REQUESTED: ({ step }) => ({
      nodes: { request: ['done', `${step.detail} requested`] },
      links: { 'request>payment': 'working' },
    }),
    STORED: () => ({
      nodes: { payment: ['working', 'Payment stored'] },
      links: { 'request>payment': 'done' },
    }),
    CHECKS_STARTED: () => ({
      nodes: { checks: ['working', 'In progress'] },
      links: { 'payment>checks': 'working' },
    }),
    CHECKS_PASSED: () => ({
      nodes: { checks: ['done', 'Passed'] },
      links: { 'payment>checks': 'done', 'checks>ledger': 'working' },
    }),
    REJECTED: ({ run }) => ({
      nodes: {
        payment: ['rejected', 'Payment rejected'],
        ledger: [
          'rejected',
          run.evidence.balances[0]
            ? `Only ${formatMoney(run.evidence.balances[0].source)} available`
            : 'Insufficient funds',
        ],
      },
      links: { 'checks>ledger': 'rejected' },
    }),
    BALANCES_AFTER: ({ run }) => ({ nodes: { account: received(run) } }),
  },
};

/** All five want the same money. The wallet can only be changed by one payment at a time. */
export const concurrentPayments: Flow = {
  columns: { wide: 5, narrow: 5 },
  nodes: [
    ...fiveRequests('Own payment'),
    {
      id: 'lock',
      label: 'Row lock',
      icon: ICONS.lock,
      expected: 'One payment at a time',
      conceptual: true,
      wide: [1, 0.68],
      narrow: [0, 1.2],
    },
    {
      id: 'wallet',
      label: 'Paying account',
      icon: ICONS.account,
      expected: 'Enough for two payments',
      wide: [2, 0.68],
      narrow: [0, 2.2],
    },
    {
      id: 'ledger',
      label: 'Ledger Service',
      icon: ICONS.ledger,
      expected: 'Posts two transfers',
      wide: [3, 0.1],
      narrow: [0, 3.2],
    },
    {
      id: 'completed',
      label: 'Successful payments',
      icon: ICONS.completed,
      expected: 'Two',
      wide: [4, 0.1],
      narrow: [0, 4.2],
    },
    {
      id: 'rejected',
      label: 'Rejected payments',
      icon: ICONS.rejected,
      expected: 'Three, for insufficient funds',
      wide: [3, 1.15],
      narrow: [0, 5.2],
    },
  ],
  links: [
    ...[1, 2, 3, 4, 5].map((number) => ({ from: `request${number}`, to: 'lock' })),
    { from: 'lock', to: 'wallet' },
    { from: 'wallet', to: 'ledger' },
    { from: 'ledger', to: 'completed' },
    { from: 'wallet', to: 'rejected', detour: 1 },
  ],
  concept:
    'The row lock explains how the ledger orders the payments. Which payment got the lock first is not recorded, so the numbers of the requests say nothing about their order.',
  outcome:
    'The ledger locks the wallet, checks the balance and posts the transfer in one transaction. After two payments, the balance was too low for the others, so they were rejected.',
  react: {
    BALANCES_BEFORE: ({ run }) => ({
      nodes: {
        wallet: [
          'idle',
          `${run.evidence.balances[0] ? formatMoney(run.evidence.balances[0].source) : ''} available`,
        ],
      },
    }),
    REQUESTED: ({ step }) => ({
      nodes: {
        ...forEachRequest(() => ['working', step.detail.replace(/ each$/, '')]),
        lock: ['working', 'One payment at a time'],
      },
      links: {
        ...forEachRequest(
          () => 'working',
          (number) => `request${number}>lock`,
        ),
        'lock>wallet': 'working',
      },
    }),
    TRANSFER: ({ seen }) => ({
      nodes: { ledger: ['done', `${quantityOf(seen('TRANSFER'), 'transfer')} posted`] },
      links: { 'lock>wallet': 'done', 'wallet>ledger': 'done' },
    }),
    COMPLETED: ({ seen }) => ({
      nodes: { completed: ['done', `${quantityOf(seen('COMPLETED'), 'payment')} completed`] },
      links: { 'ledger>completed': 'done' },
    }),
    REJECTED: ({ seen }) => ({
      nodes: { rejected: ['rejected', `${quantityOf(seen('REJECTED'), 'payment')} rejected`] },
      links: { 'wallet>rejected': 'rejected' },
    }),
    BALANCES_AFTER: ({ run }) => {
      const effect = balanceEffect(run);
      return effect
        ? {
            nodes: {
              lock: ['done', 'One payment at a time'],
              wallet: ['done', `${formatMoney(effect.last.source)} remaining`],
            },
          }
        : null;
    },
  },
  finish: (run) => {
    const { requests } = run.evidence;
    const describe = (number: number): [FlowTone, string] => {
      const status = requests.find((request) => request.number === number)?.httpStatus ?? 0;
      return status === 201
        ? ['done', 'Completed']
        : status >= 400
          ? ['rejected', 'Rejected']
          : ['pending', 'Accepted'];
    };
    return requests.length === 0
      ? {}
      : {
          nodes: forEachRequest(describe),
          links: forEachRequest(
            (number) => describe(number)[0],
            (number) => `request${number}>lock`,
          ),
        };
  },
};
