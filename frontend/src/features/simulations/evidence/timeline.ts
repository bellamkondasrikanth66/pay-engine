import type { Run } from '../api';
import type { FlowTone } from '../flow/model';
import { describeRunStatus, isFinished } from '../status';
import { describeChecks } from './findings';
import { kindOf, type StepKind } from './steps';
import { describeStep } from './wording';

export type GroupName =
  | 'Preparation'
  | 'Request processing'
  | 'Risk decision'
  | 'Financial posting'
  | 'Recovery'
  | 'Refund'
  | 'Event delivery'
  | 'Verification';

export type TimelineEntry = {
  title: string;
  detail: string;
  source: string;
  at: string;
  /** "idle" is an ordinary step. All others matter for the payment or the money, and stand out. */
  tone: FlowTone;
};

export type TimelineGroup = { name: GroupName; entries: TimelineEntry[] };

const LAB = 'Simulation Lab';

const GROUPS: Record<StepKind, [name: GroupName, tone?: FlowTone]> = {
  ACCOUNTS_OPENED: ['Preparation'],
  FUNDED: ['Preparation'],
  BALANCES_BEFORE: ['Preparation'],
  SCOPE_FIXED: ['Preparation'],
  REQUESTED: ['Request processing'],
  DUPLICATES_RECOGNIZED: ['Request processing', 'repeated'],
  STORED: ['Request processing'],
  CHECKS_STARTED: ['Request processing'],
  CHECKS_PASSED: ['Request processing'],
  ALERT: ['Risk decision', 'pending'],
  HELD: ['Risk decision', 'pending'],
  TRANSFER: ['Financial posting', 'done'],
  COMPLETED: ['Financial posting', 'done'],
  REJECTED: ['Financial posting', 'rejected'],
  RETRY_SCHEDULED: ['Recovery', 'pending'],
  RETRIED: ['Recovery'],
  OUTCOME_UNKNOWN: ['Recovery', 'pending'],
  REFUND_REQUESTED: ['Refund'],
  REFUND_STARTED: ['Refund'],
  REVERSAL: ['Refund', 'refunded'],
  REFUNDED: ['Refund', 'refunded'],
  REFUND_REPEATED: ['Refund', 'repeated'],
  REFUND_REFUSED: ['Refund', 'rejected'],
  EVENT_STORED: ['Event delivery'],
  NOTIFICATIONS_CHECKED: ['Event delivery'],
  EVENT_PUBLISHED: ['Event delivery', 'done'],
  NOTIFIED: ['Event delivery', 'done'],
  BALANCES_BETWEEN: ['Verification'],
  BALANCES_AFTER: ['Verification'],
  LEDGER_EXAMINED: ['Verification'],
  PAYMENTS_COMPARED: ['Verification'],
  OTHER: ['Request processing'],
};

/** These steps belong to what has led to them: a risk decision or a recovery. */
const CONTINUES: Partial<Record<GroupName, StepKind[]>> = {
  'Risk decision': ['REJECTED'],
  Recovery: ['CHECKS_PASSED', 'COMPLETED'],
};

const ENDS: Record<string, FlowTone> = { PASSED: 'done', FAILED: 'rejected', INCONCLUSIVE: 'pending' };

/**
 * Every recorded step in the order in which the service has returned it. Only neighbours form a group,
 * so that no step has to move. That is why a name can appear twice.
 */
export function readTimeline(run: Run): TimelineGroup[] {
  const groups: TimelineGroup[] = [];
  const add = (name: GroupName, entry: TimelineEntry) => {
    const current = groups.at(-1);
    if (current?.name === name) {
      current.entries.push(entry);
    } else {
      groups.push({ name, entries: [entry] });
    }
  };

  add('Preparation', {
    title: 'Simulation requested',
    detail: '',
    source: LAB,
    at: run.createdAt,
    tone: 'idle',
  });
  for (const step of run.steps) {
    const kind = kindOf(step);
    const [name, tone = 'idle'] = GROUPS[kind];
    const current = groups.at(-1)?.name;
    add(current && CONTINUES[current]?.includes(kind) ? current : name, {
      ...describeStep(step),
      source: step.source,
      at: step.occurredAt,
      tone,
    });
  }
  if (isFinished(run.status) && run.completedAt) {
    add('Verification', {
      title: `Simulation ${describeRunStatus(run.status).label.toLowerCase()}`,
      detail: describeChecks(run) ?? '',
      source: LAB,
      at: run.completedAt,
      tone: ENDS[run.status] ?? 'idle',
    });
  }
  return groups;
}
