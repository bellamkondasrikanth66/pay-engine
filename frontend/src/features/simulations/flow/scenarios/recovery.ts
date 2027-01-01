import { timeBetween } from '../../evidence/steps';
import { formatDuration } from '../../status';
import { ICONS } from '../icons';
import type { Change, Flow } from '../model';
import { countTransfers, quantityOf } from './common';

/** The transfer arrives, and its answer does not. A second way leads to the same transfer. */
export const lostResponse: Flow = {
  columns: { wide: 5, narrow: 1 },
  nodes: [
    {
      id: 'request',
      label: 'Payment request',
      icon: ICONS.request,
      expected: 'One payment',
      wide: [0, 0],
      narrow: [0, 0],
    },
    {
      id: 'payment',
      label: 'Payment Service',
      icon: ICONS.payment,
      expected: 'Does not know the outcome',
      wide: [1, 0],
      narrow: [0, 1],
    },
    {
      id: 'ledger',
      label: 'Ledger Service',
      icon: ICONS.ledger,
      expected: 'Posts the transfer',
      wide: [3, 0],
      narrow: [0, 2],
    },
    {
      id: 'recovery',
      label: 'Payment recovery',
      icon: ICONS.recovery,
      expected: 'Starts on its own',
      wide: [1, 1.1],
      narrow: [0, 3],
    },
    {
      id: 'lookup',
      label: 'Reference lookup',
      icon: ICONS.lookup,
      expected: 'Finds the transfer',
      conceptual: true,
      wide: [3, 1.1],
      narrow: [0, 4],
    },
    {
      id: 'completed',
      label: 'Payment outcome',
      icon: ICONS.completed,
      expected: 'Completed, moved once',
      wide: [4, 1.1],
      narrow: [0, 5],
    },
  ],
  links: [
    { from: 'request', to: 'payment' },
    { from: 'payment', to: 'ledger', bend: -16 },
    {
      from: 'ledger',
      to: 'payment',
      bend: 16,
      detour: 1,
      dashed: true,
      expected: { tone: 'rejected', label: 'Response lost' },
    },
    { from: 'payment', to: 'recovery', detour: 2 },
    { from: 'recovery', to: 'lookup' },
    { from: 'lookup', to: 'ledger', detour: 1 },
    { from: 'lookup', to: 'completed' },
  ],
  concept:
    'The lookup has no recorded event of its own. It follows from the completed payment, which names the transfer that the ledger had posted before the response was lost.',
  outcome:
    'The ledger had posted the transfer although nobody heard its answer. Recovery did not send the payment again. It asked for the stored reference, found the transfer and completed the payment.',
  react: {
    REQUESTED: ({ step }) => ({
      nodes: { request: ['done', `${step.detail} requested`] },
      links: { 'request>payment': 'working' },
    }),
    STORED: () => ({
      nodes: { payment: ['working', 'Payment stored'] },
      links: { 'request>payment': 'done' },
    }),
    CHECKS_PASSED: () => ({
      nodes: { payment: ['working', 'Transfer requested'] },
      links: { 'payment>ledger': 'working' },
    }),
    TRANSFER: ({ seen }) => ({
      nodes: { ledger: countTransfers(seen('TRANSFER')) },
      links: { 'payment>ledger': 'done' },
    }),
    OUTCOME_UNKNOWN: () => ({
      nodes: {
        payment: ['pending', 'Outcome unknown'],
        recovery: ['pending', 'Waiting for its turn'],
        completed: ['pending', 'Pending confirmation'],
      },
      links: { 'ledger>payment': ['rejected', 'Response lost'], 'payment>recovery': 'pending' },
    }),
    COMPLETED: ({ run, step }) => {
      const waited = timeBetween(run, 'OUTCOME_UNKNOWN', 'COMPLETED');
      // Only if it is the very transfer that was posted before.
      const found = run.evidence.ledgerTransactions.some(({ id }) => step.detail.includes(id));
      return {
        nodes: {
          payment: ['done', 'Outcome confirmed'],
          recovery: ['done', waited === null ? 'Finished' : `Finished after ${formatDuration(waited)}`],
          completed: ['done', 'Payment completed'],
          ...(found && { lookup: ['done', 'Existing transfer found'] }),
        },
        links: {
          'payment>recovery': 'done',
          'recovery>lookup': 'done',
          'lookup>completed': 'done',
          ...(found && { 'lookup>ledger': 'done' }),
        },
      };
    },
  },
  finish: ({ evidence }) => {
    const transfers = evidence.ledgerTransactions.filter(({ type }) => type === 'TRANSFER').length;
    return transfers === 1 ? { nodes: { ledger: ['done', 'Exactly one transfer'] } } : {};
  },
};

/** The direct way is closed for a moment. A stored retry goes around. */
export const serviceOutage: Flow = {
  columns: { wide: 5, narrow: 1 },
  nodes: [
    {
      id: 'request',
      label: 'Payment request',
      icon: ICONS.request,
      expected: 'One payment',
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
      id: 'retry',
      label: 'Scheduled retry',
      icon: ICONS.recovery,
      expected: 'Tries again later',
      wide: [2, 0.95],
      narrow: [0, 2],
    },
    {
      id: 'ledger',
      label: 'Ledger Service',
      icon: ICONS.ledger,
      expected: 'Unavailable at first',
      wide: [3, 0],
      narrow: [0, 3],
    },
    {
      id: 'completed',
      label: 'Payment outcome',
      icon: ICONS.completed,
      expected: 'Completed, moved once',
      wide: [4, 0],
      narrow: [0, 4],
    },
  ],
  links: [
    { from: 'request', to: 'payment' },
    {
      from: 'payment',
      to: 'ledger',
      detour: 1,
      dashed: true,
      expected: { tone: 'rejected', label: 'First attempt' },
    },
    { from: 'payment', to: 'retry' },
    { from: 'retry', to: 'ledger' },
    { from: 'ledger', to: 'completed' },
  ],
  outcome:
    'The payment was stored before the ledger was called, so the outage could not lose it. The payment service tried again on its own, with the same reference, and the money moved once.',
  react: {
    REQUESTED: ({ step }) => ({
      nodes: { request: ['done', `${step.detail} requested`] },
      links: { 'request>payment': 'working' },
    }),
    STORED: () => ({
      nodes: { payment: ['working', 'Payment stored'] },
      links: { 'request>payment': 'done' },
    }),
    CHECKS_PASSED: ({ seen }) => {
      const links: Change['links'] =
        seen('RETRIED') > 0
          ? { 'retry>ledger': 'working' }
          : { 'payment>ledger': ['working', 'First attempt'] };
      return { nodes: { payment: ['working', 'Transfer requested'] }, links };
    },
    RETRY_SCHEDULED: () => ({
      nodes: {
        payment: ['pending', 'Waiting for the retry'],
        ledger: ['rejected', 'Unavailable'],
        retry: ['pending', 'Retry stored'],
      },
      links: { 'payment>ledger': ['rejected', 'First attempt failed'], 'payment>retry': 'pending' },
    }),
    RETRIED: ({ run, seen }) => {
      const waited = timeBetween(run, 'RETRY_SCHEDULED', 'RETRIED');
      const first = seen('RETRIED') === 1 && waited !== null;
      return {
        nodes: {
          retry: [
            'working',
            first ? `Retried after ${formatDuration(waited)}` : `Attempt ${seen('RETRIED')}`,
          ],
          payment: ['working', 'Checking the accounts again'],
        },
        links: { 'payment>retry': 'done' },
      };
    },
    TRANSFER: ({ seen }) => ({
      nodes: { ledger: countTransfers(seen('TRANSFER')) },
      links: { 'retry>ledger': 'done' },
    }),
    COMPLETED: ({ seen }) => ({
      nodes: {
        payment: ['done', 'Payment completed'],
        retry: ['done', `${quantityOf(seen('RETRIED'), 'retry')} needed`],
        completed: ['done', 'Payment completed'],
      },
      links: { 'ledger>completed': 'done' },
    }),
  },
};

/** The money and the message take two ways, and only the message is late. */
export const delayedNotification: Flow = {
  columns: { wide: 4, narrow: 1 },
  nodes: [
    {
      id: 'request',
      label: 'Payment request',
      icon: ICONS.request,
      expected: 'One payment',
      wide: [0, 0],
      narrow: [0, 0],
    },
    {
      id: 'payment',
      label: 'Payment Service',
      icon: ICONS.payment,
      expected: 'Does not wait for messages',
      wide: [1, 0],
      narrow: [0, 1],
    },
    {
      id: 'ledger',
      label: 'Ledger Service',
      icon: ICONS.ledger,
      expected: 'Posts one transfer',
      wide: [2, 0],
      narrow: [0, 2],
    },
    {
      id: 'completed',
      label: 'Payment completed',
      icon: ICONS.completed,
      expected: 'Before any message',
      wide: [3, 0],
      narrow: [0, 3],
    },
    {
      id: 'outbox',
      label: 'Transactional outbox',
      icon: ICONS.outbox,
      expected: 'Keeps the event',
      wide: [1, 1.15],
      narrow: [0, 4.6],
    },
    {
      id: 'kafka',
      label: 'Kafka',
      icon: ICONS.kafka,
      expected: 'Gets the event later',
      wide: [2, 1.15],
      narrow: [0, 5.6],
    },
    {
      id: 'notification',
      label: 'Notification Service',
      icon: ICONS.notification,
      expected: 'Notifies both accounts',
      wide: [3, 1.15],
      narrow: [0, 6.6],
    },
  ],
  lanes: [
    { label: 'Financial path', nodes: ['request', 'payment', 'ledger', 'completed'] },
    { label: 'Asynchronous path', nodes: ['outbox', 'kafka', 'notification'] },
  ],
  links: [
    { from: 'request', to: 'payment' },
    { from: 'payment', to: 'ledger' },
    { from: 'ledger', to: 'completed' },
    { from: 'payment', to: 'outbox', detour: 1 },
    { from: 'outbox', to: 'kafka' },
    { from: 'kafka', to: 'notification' },
  ],
  outcome:
    'The event was stored in the same transaction as the completed payment, so it could not get lost. Its publication was delayed on purpose. The payment did not wait for it.',
  react: {
    REQUESTED: ({ step }) => ({
      nodes: { request: ['done', `${step.detail} requested`] },
      links: { 'request>payment': 'working' },
    }),
    STORED: () => ({
      nodes: { payment: ['working', 'Payment stored'] },
      links: { 'request>payment': 'done' },
    }),
    CHECKS_PASSED: () => ({
      nodes: { payment: ['working', 'Transfer requested'] },
      links: { 'payment>ledger': 'working' },
    }),
    TRANSFER: ({ seen }) => ({
      nodes: { ledger: countTransfers(seen('TRANSFER')) },
      links: { 'payment>ledger': 'done' },
    }),
    COMPLETED: ({ run }) => {
      const took = timeBetween(run, 'REQUESTED', 'COMPLETED');
      return {
        nodes: {
          payment: ['done', 'Payment completed'],
          completed: ['done', took === null ? 'No message needed' : `After ${formatDuration(took)}`],
        },
        links: { 'ledger>completed': 'done' },
      };
    },
    EVENT_STORED: () => ({
      nodes: { outbox: ['pending', 'Event stored'] },
      links: { 'payment>outbox': 'done' },
    }),
    NOTIFICATIONS_CHECKED: ({ step }) => ({
      nodes: {
        notification: ['pending', /^\d+ found$/.test(step.detail) ? step.detail : 'Not notified yet'],
      },
    }),
    EVENT_PUBLISHED: ({ run }) => {
      const waited = timeBetween(run, 'EVENT_STORED', 'EVENT_PUBLISHED');
      return {
        nodes: {
          outbox: ['done', waited === null ? 'Event published' : `Published after ${formatDuration(waited)}`],
          kafka: ['done', 'Event confirmed'],
        },
        links: { 'outbox>kafka': 'done' },
      };
    },
    NOTIFIED: ({ run }) => {
      const delay = timeBetween(run, 'COMPLETED', 'NOTIFIED');
      return {
        nodes: {
          notification: [
            'done',
            delay === null ? 'Both accounts notified' : `Notified ${formatDuration(delay)} after the payment`,
          ],
        },
        links: { 'kafka>notification': 'done' },
      };
    },
  },
};
