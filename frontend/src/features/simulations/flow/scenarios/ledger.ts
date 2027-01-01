import { formatMoney } from '@/lib/money';

import type { Run } from '../../api';
import { ICONS } from '../icons';
import type { Flow, FlowTone } from '../model';

const reversed = ({ evidence: { ledgerTransactions } }: Run) =>
  formatMoney(ledgerTransactions.find(({ type }) => type === 'REVERSAL')?.amount ?? '0.00');

/** Out and back again. Both postings stay. */
export const paymentRefund: Flow = {
  columns: { wide: 3, narrow: 1 },
  nodes: [
    {
      id: 'source',
      label: 'Paying account',
      icon: ICONS.account,
      expected: 'Gets everything back',
      wide: [0, 0.55],
      narrow: [0, 0],
    },
    {
      id: 'transfer',
      label: 'Original transfer',
      icon: ICONS.ledger,
      expected: 'Stays in the ledger',
      wide: [1, 0],
      narrow: [0, 1],
    },
    {
      id: 'destination',
      label: 'Receiving account',
      icon: ICONS.account,
      expected: 'Returns the amount',
      wide: [2, 0.55],
      narrow: [0, 2],
    },
    {
      id: 'reversal',
      label: 'Compensating reversal',
      icon: ICONS.refund,
      expected: 'A second posting',
      wide: [1, 1.1],
      narrow: [0, 3],
    },
  ],
  links: [
    { from: 'source', to: 'transfer' },
    { from: 'transfer', to: 'destination' },
    { from: 'destination', to: 'reversal' },
    { from: 'reversal', to: 'source', detour: 1 },
  ],
  outcome:
    'The refund did not change or delete the original transfer. It added a second posting in the opposite direction, which refers to the first one. Both stay in the ledger for good.',
  react: {
    BALANCES_BEFORE: ({ run: { evidence } }) => {
      const [before] = evidence.balances;
      return before
        ? {
            nodes: {
              source: ['idle', `${formatMoney(before.source)} before`],
              destination: ['idle', `${formatMoney(before.destination)} before`],
            },
          }
        : null;
    },
    REQUESTED: ({ step }) => ({
      nodes: { transfer: ['working', `${step.detail} requested`] },
      links: { 'source>transfer': 'working' },
    }),
    TRANSFER: ({ step }) => ({
      nodes: { transfer: ['done', `${step.detail.split(',')[0]} posted`] },
      links: { 'source>transfer': 'done', 'transfer>destination': 'done' },
    }),
    BALANCES_BETWEEN: ({ run: { evidence } }) => {
      const between = evidence.balances.find(({ moment }) => moment === 'After the payment');
      return between
        ? {
            nodes: {
              source: ['done', `${formatMoney(between.source)} after the payment`],
              destination: ['done', `${formatMoney(between.destination)} after the payment`],
            },
          }
        : null;
    },
    REFUND_REQUESTED: () => ({
      nodes: { reversal: ['working', 'Full refund requested'] },
      links: { 'destination>reversal': 'working' },
    }),
    REVERSAL: ({ step }) => ({
      nodes: { reversal: ['refunded', `${step.detail.split(',')[0]} returned`] },
      links: { 'destination>reversal': 'refunded', 'reversal>source': 'refunded' },
    }),
    REFUND_REPEATED: () => ({ nodes: { reversal: ['refunded', 'Repeated request had no effect'] } }),
    REFUND_REFUSED: () => ({ nodes: { reversal: ['refunded', 'Second refund refused'] } }),
    BALANCES_AFTER: ({ run: { evidence } }) => {
      const [before, after] = [evidence.balances[0], evidence.balances.at(-1)];
      if (!before || !after || before === after) {
        return null;
      }
      const describe = (first: string, last: string): [FlowTone, string] =>
        first === last
          ? ['done', `${formatMoney(last)}, restored`]
          : ['rejected', `${formatMoney(last)}, not restored`];
      return {
        nodes: {
          source: describe(before.source, after.source),
          destination: describe(before.destination, after.destination),
        },
      };
    },
  },
  finish: (run) =>
    run.evidence.ledgerTransactions.some(({ type }) => type === 'REVERSAL')
      ? { nodes: { reversal: ['refunded', `${reversed(run)} returned`] } }
      : {},
};

const SCOPES = [
  { id: 'workspace', title: 'Your workspace' },
  { id: 'simulations', title: 'Your simulations' },
] as const;

const scopeOf = (title: string) =>
  SCOPES.find((scope) => title.toLowerCase().endsWith(scope.title.toLowerCase()));

/** Independent sources are compared with each other, separately for each area. */
export const financialIntegrity: Flow = {
  columns: { wide: 3, narrow: 2 },
  nodes: [
    {
      id: 'entries',
      label: 'Ledger entries',
      icon: ICONS.ledger,
      expected: '',
      small: true,
      wide: [0, 0],
      narrow: [0, 0],
    },
    {
      id: 'wallets',
      label: 'Wallet balances',
      icon: ICONS.account,
      expected: '',
      small: true,
      wide: [0, 0.36],
      narrow: [1, 0],
    },
    {
      id: 'funding',
      label: 'Funding account',
      icon: ICONS.funding,
      expected: '',
      small: true,
      wide: [0, 0.72],
      narrow: [0, 0.5],
    },
    {
      id: 'payments',
      label: 'Payments',
      icon: ICONS.payment,
      expected: '',
      small: true,
      wide: [0, 1.08],
      narrow: [1, 0.5],
    },
    {
      id: 'comparison',
      label: 'Independent comparison',
      icon: ICONS.reconciliation,
      expected: 'Reads, and changes nothing',
      wide: [1, 0.5],
      narrow: [0, 1.7],
    },
    {
      id: 'workspace',
      label: 'Your workspace',
      icon: ICONS.completed,
      expected: 'Accounts and payments',
      wide: [2, 0.08],
      narrow: [0, 2.7],
    },
    {
      id: 'simulations',
      label: 'Your simulations',
      icon: ICONS.lab,
      expected: 'Separate lab accounts',
      wide: [2, 1],
      narrow: [0, 3.7],
    },
  ],
  links: [
    { from: 'entries', to: 'comparison' },
    { from: 'wallets', to: 'comparison' },
    { from: 'funding', to: 'comparison' },
    { from: 'payments', to: 'comparison' },
    { from: 'comparison', to: 'workspace' },
    { from: 'comparison', to: 'simulations', detour: 1 },
  ],
  outcome:
    'The ledger recalculated its balances from its entries, and the payments were compared with the postings one by one. This covers your workspace and your simulations only, not the records of other visitors.',
  react: {
    SCOPE_FIXED: () => ({
      nodes: {
        comparison: ['working', 'Areas determined'],
        workspace: ['idle', 'Not compared yet'],
        simulations: ['idle', 'Not compared yet'],
      },
    }),
    LEDGER_EXAMINED: ({ step }) => ({
      nodes: {
        entries: ['done', ''],
        wallets: ['done', ''],
        funding: ['done', ''],
        comparison: ['working', step.detail],
        ...(scopeOf(step.title) && { [scopeOf(step.title)?.id ?? '']: ['working', 'Ledger recalculated'] }),
      },
      links: { 'entries>comparison': 'done', 'wallets>comparison': 'done', 'funding>comparison': 'done' },
    }),
    PAYMENTS_COMPARED: ({ step }) => {
      const scope = scopeOf(step.title);
      return {
        nodes: {
          payments: ['done', ''],
          comparison: ['working', step.detail],
          ...(scope && { [scope.id]: ['working', 'Payments compared'] }),
        },
        links: { 'payments>comparison': 'done', ...(scope && { [`comparison>${scope.id}`]: 'working' }) },
      };
    },
  },
  finish: ({ evidence: { expectations } }) => {
    const nodes: Record<string, [FlowTone, string]> = {};
    const links: Record<string, FlowTone> = {};
    for (const { id, title } of SCOPES) {
      const checks = expectations.filter((check) => check.title.startsWith(`${title}:`));
      const passed = checks.filter(({ outcome }) => outcome === 'CONFIRMED').length;
      if (checks.length > 0) {
        const tone = checks.some(({ outcome }) => outcome === 'CONTRADICTED')
          ? 'rejected'
          : passed === checks.length
            ? 'done'
            : 'pending';
        nodes[id] = [tone, `${passed} of ${checks.length} checks passed`];
        links[`comparison>${id}`] = tone;
      }
    }
    return Object.keys(nodes).length > 0
      ? { nodes: { ...nodes, comparison: ['done', 'Comparison finished'] }, links }
      : {};
  },
};
