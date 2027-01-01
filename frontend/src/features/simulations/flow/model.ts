import type { LucideIcon } from 'lucide-react';

import type { Run } from '../api';
import { describeChecks } from '../evidence/findings';
import { kindOf, type Step, type StepKind } from '../evidence/steps';
import { describeStep } from '../evidence/wording';
import { describeRunStatus, isFinished } from '../status';

/** What is known about a part of a diagram. The colour never stands alone, see SimulationNode. */
export type FlowTone = 'idle' | 'working' | 'done' | 'repeated' | 'pending' | 'rejected' | 'refunded';

/** Columns and rows can be fractions. */
type Place = [column: number, row: number];

export type FlowNode = {
  id: string;
  label: string;
  icon: LucideIcon;
  /** What a visitor can expect from it. A diagram of a run shows only what was recorded instead. */
  expected: string;
  wide: Place;
  narrow: Place;
  /** One of several small boxes, such as a single request */
  small?: boolean;
  /** Part of the explanation. The services record no event of its own for it. */
  conceptual?: boolean;
};

export type FlowLink = {
  from: string;
  to: string;
  /** Curves the line, so that two lines between the same nodes stay apart. */
  bend?: number;
  /** Only on a narrow screen: how far the line goes around the nodes between its ends. */
  detour?: number;
  dashed?: boolean;
  /** For the diagram of what is expected to happen */
  expected?: { tone: FlowTone; label?: string };
};

export type NodeState = { tone: FlowTone; note: string };
export type LinkState = { tone: FlowTone; label?: string };

/** What a recorded step says about the diagram. */
export type Change = {
  nodes?: Record<string, [tone: FlowTone, note: string]>;
  links?: Record<string, FlowTone | [tone: FlowTone, label: string]>;
};

export type FlowContext = {
  run: Run;
  step: Step;
  /** How many steps of a kind have been recorded so far, including this one */
  seen: (kind: StepKind) => number;
};

export type Flow = {
  nodes: FlowNode[];
  links: FlowLink[];
  columns: { wide: number; narrow: number };
  /** Parts of the diagram with a name of their own, from one row to another */
  lanes?: { label: string; nodes: string[] }[];
  /** Says which parts are concepts and not recorded events */
  concept?: string;
  /** Why the run ended like this, for a run that has passed */
  outcome: string;
  /** Null if the diagram does not show a step. The timeline always does. */
  react: Partial<Record<StepKind, (context: FlowContext) => Change | null>>;
  /** What is only known when the run has ended */
  finish?: (run: Run) => Change;
};

/** One moment of a run. It contains everything that was recorded until then. */
export type Frame = {
  title: string;
  text: string;
  source: string;
  at: string;
  nodes: Readonly<Record<string, NodeState>>;
  links: Readonly<Record<string, LinkState>>;
  /** The nodes and links that this moment has changed */
  changed: ReadonlySet<string>;
};

export const linkId = ({ from, to }: Pick<FlowLink, 'from' | 'to'>) => `${from}>${to}`;

/**
 * The moments of a run, in the order in which the services have reported them. Each one belongs to
 * one recorded step and has its time. Nothing is added for steps that are missing.
 */
export function readFrames(flow: Flow, run: Run): Frame[] {
  const frames: Frame[] = [];
  const counts = new Map<StepKind, number>();

  const add = (change: Change, about: Pick<Frame, 'title' | 'text' | 'source' | 'at'>) => {
    const previous = frames.at(-1);
    const nodes = { ...previous?.nodes };
    const links = { ...previous?.links };
    const changed = new Set<string>();
    for (const [id, [tone, note]] of Object.entries(change.nodes ?? {})) {
      nodes[id] = { tone, note };
      changed.add(id);
    }
    for (const [id, state] of Object.entries(change.links ?? {})) {
      links[id] = typeof state === 'string' ? { tone: state } : { tone: state[0], label: state[1] };
      changed.add(id);
    }
    frames.push({ ...about, nodes, links, changed });
  };

  for (const step of run.steps) {
    const kind = kindOf(step);
    counts.set(kind, (counts.get(kind) ?? 0) + 1);
    const change = flow.react[kind]?.({ run, step, seen: (other) => counts.get(other) ?? 0 });
    if (change) {
      const { title, detail } = describeStep(step);
      add(change, { title, text: detail, source: step.source, at: step.occurredAt });
    }
  }
  if (isFinished(run.status) && run.completedAt) {
    add(flow.finish?.(run) ?? {}, {
      title: `Simulation ${describeRunStatus(run.status).label.toLowerCase()}`,
      text: describeChecks(run) ?? '',
      source: 'Simulation Lab',
      at: run.completedAt,
    });
  }
  return frames;
}

/** The diagram before a run. It shows what should happen, without any result. */
export function expectedFrame(flow: Flow): Pick<Frame, 'nodes' | 'links' | 'changed'> {
  return {
    nodes: Object.fromEntries(flow.nodes.map(({ id, expected }) => [id, { tone: 'idle', note: expected }])),
    links: Object.fromEntries(
      flow.links.map((link) => [linkId(link), link.expected ?? { tone: 'idle' as const }]),
    ),
    changed: new Set(),
  };
}
