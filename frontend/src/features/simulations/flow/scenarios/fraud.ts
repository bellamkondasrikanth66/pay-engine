import type { Run } from '../../api';
import { countPostings } from '../../evidence/findings';
import { ICONS } from '../icons';
import type { Change, Flow } from '../model';

/** Only after the ledger was asked, and not because nothing is known. */
const confirmNoTransfer = (run: Run): Change =>
  countPostings(run, 'TRANSFER') === 0 ? { nodes: { ledger: ['idle', 'No transfer posted'] } } : {};

/** Stops in front of the ledger, until a person has decided. */
export const highValuePayment: Flow = {
  columns: { wide: 5, narrow: 1 },
  nodes: [
    {
      id: 'request',
      label: 'Payment request',
      icon: ICONS.request,
      expected: 'An unusually large amount',
      wide: [0, 0],
      narrow: [0, 0],
    },
    {
      id: 'account',
      label: 'Account Service',
      icon: ICONS.account,
      expected: 'Validates both accounts',
      wide: [1, 0],
      narrow: [0, 1],
    },
    {
      id: 'fraud',
      label: 'Fraud Service',
      icon: ICONS.fraud,
      expected: 'Asks for a review',
      wide: [2, 0],
      narrow: [0, 2],
    },
    {
      id: 'review',
      label: 'Manual review',
      icon: ICONS.review,
      expected: 'Holds the payment',
      wide: [3, 0],
      narrow: [0, 3],
    },
    {
      id: 'ledger',
      label: 'Ledger Service',
      icon: ICONS.ledger,
      expected: 'Not reached',
      wide: [4, 0],
      narrow: [0, 4],
    },
  ],
  links: [
    { from: 'request', to: 'account' },
    { from: 'account', to: 'fraud' },
    { from: 'fraud', to: 'review' },
    { from: 'review', to: 'ledger', dashed: true },
  ],
  outcome:
    'The fraud rules are asked before the ledger. They wanted a person to look at this payment, so it is on hold: neither completed nor rejected, and no money has moved.',
  react: {
    REQUESTED: ({ step }) => ({
      nodes: { request: ['done', `${step.detail} requested`] },
      links: { 'request>account': 'working' },
    }),
    CHECKS_STARTED: () => ({
      nodes: { account: ['working', 'Validating accounts'] },
      links: { 'request>account': 'done' },
    }),
    ALERT: () => ({
      nodes: { account: ['done', 'Accounts validated'], fraud: ['pending', 'Review required'] },
      links: { 'account>fraud': 'done' },
    }),
    HELD: () => ({
      nodes: { review: ['pending', 'Payment held for review'] },
      links: { 'fraud>review': 'pending' },
    }),
  },
  finish: confirmNoTransfer,
};

/** The way to the ledger exists, but the payment never takes it. */
export const fraudulentPayment: Flow = {
  columns: { wide: 4, narrow: 1 },
  nodes: [
    {
      id: 'request',
      label: 'Payment request',
      icon: ICONS.request,
      expected: 'A very high amount',
      wide: [0, 0.5],
      narrow: [0, 0],
    },
    {
      id: 'payment',
      label: 'Payment Service',
      icon: ICONS.payment,
      expected: 'Asks before it pays',
      wide: [1, 0.5],
      narrow: [0, 1],
    },
    {
      id: 'fraud',
      label: 'Fraud Service',
      icon: ICONS.fraud,
      expected: 'Declines the payment',
      wide: [2, 0.5],
      narrow: [0, 2],
    },
    {
      id: 'declined',
      label: 'Payment declined',
      icon: ICONS.rejected,
      expected: 'Final decision',
      wide: [3, 0],
      narrow: [0, 3],
    },
    {
      id: 'ledger',
      label: 'Ledger Service',
      icon: ICONS.ledger,
      expected: 'Never contacted',
      wide: [3, 1],
      narrow: [0, 4],
    },
  ],
  links: [
    { from: 'request', to: 'payment' },
    { from: 'payment', to: 'fraud' },
    { from: 'fraud', to: 'declined' },
    { from: 'fraud', to: 'ledger', dashed: true, detour: 1 },
  ],
  outcome:
    'The decision came before the ledger was involved. Without a transfer there are no ledger entries, so the balances of both customers stay the same.',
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
      nodes: { payment: ['working', 'Checks started'] },
      links: { 'payment>fraud': 'working' },
    }),
    ALERT: () => ({
      nodes: { fraud: ['rejected', 'Payment refused'] },
      links: { 'payment>fraud': 'done' },
    }),
    REJECTED: () => ({
      nodes: { payment: ['rejected', 'Payment rejected'], declined: ['rejected', 'No money moved'] },
      links: { 'fraud>declined': 'rejected' },
    }),
  },
  finish: confirmNoTransfer,
};
