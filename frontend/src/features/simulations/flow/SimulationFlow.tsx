import { InfoIcon } from 'lucide-react';
import { useMemo } from 'react';

import { Card, CardHeader } from '@/components/shared/Card';

import type { Run, Simulation } from '../api';
import { summarize } from '../evidence/results';
import { formatDuration, formatElapsed, isFinished } from '../status';
import { FlowDiagram } from './FlowDiagram';
import { FundingComparison } from './FundingComparison';
import { FundsComparison } from './FundsComparison';
import { expectedFrame, type Flow, type Frame, readFrames } from './model';
import { ReplayControls, ReplayProgress } from './ReplayControls';
import { flowOf } from './scenarios';
import { useReplay } from './useReplay';

type SimulationFlowProps = { run: Run; recorded?: boolean };

/** How the requests and the money have moved, according to the evidence of a run. */
export function SimulationFlow({ run, recorded = false }: SimulationFlowProps) {
  const flow = flowOf(run.scenarioId);
  // Another run begins without the replay of the one before.
  return flow ? <RunFlow key={run.id} flow={flow} run={run} recorded={recorded} /> : null;
}

function RunFlow({ flow, run, recorded }: { flow: Flow; run: Run; recorded: boolean }) {
  const frames = useMemo(() => readFrames(flow, run), [flow, run]);
  const replay = useReplay(frames.length);
  const finished = isFinished(run.status);
  const replaying = finished && replay.position !== null && !replay.atEnd;
  const frame = (finished && replay.position !== null && frames[replay.position]) || frames.at(-1);
  return (
    <Card aria-labelledby="flow-title" className="overflow-hidden">
      <CardHeader
        title="Transaction flow"
        id="flow-title"
        description={finished ? describeReplay(run) : 'Live, as the services report it'}
      >
        {finished && <ReplayControls replay={replay} frames={frames} recorded={recorded} />}
      </CardHeader>
      {finished && <ReplayProgress position={replay.position} length={frames.length} />}
      <div className="px-3 pb-3 sm:px-6">
        <FlowDiagram
          flow={flow}
          frame={frame}
          label={`Diagram of the transaction flow. ${summarize(run)}`}
          emphasize={!finished || replaying}
        />
        <Sequence frames={frames} start={run.createdAt} />
      </div>
      {run.scenarioId === 'insufficient-balance' && <FundsComparison run={run} />}
      {run.scenarioId === 'financial-integrity' && <FundingComparison run={run} />}
      <div className="min-h-24 border-t bg-muted/60 px-4 py-3 sm:min-h-16 sm:px-6">
        {run.status === 'PASSED' && !replaying ? (
          <p className="max-w-6xl text-pretty">{flow.outcome}</p>
        ) : frame ? (
          <Caption frame={frame} start={run.createdAt} />
        ) : (
          <p className="text-muted-foreground">Waiting for the first evidence of the services.</p>
        )}
        <Concept flow={flow} />
      </div>
    </Card>
  );
}

const describeReplay = ({ durationMs }: Run) =>
  `Drawn from recorded evidence. A replay sends no payment.${
    durationMs === null ? '' : ` The run itself took ${formatDuration(durationMs)}.`
  }`;

/** What a scenario is meant to show. It contains no result, because nothing has happened yet. */
export function ExpectedFlow({ simulation }: { simulation: Simulation }) {
  const flow = flowOf(simulation.id);
  const frame = useMemo(() => flow && expectedFrame(flow), [flow]);
  return flow ? (
    <Card aria-labelledby="flow-title" className="overflow-hidden">
      <CardHeader
        title="Expected flow"
        id="flow-title"
        description="A concept of what should happen. Nothing has been executed yet."
      />
      <div className="px-3 pb-3 sm:px-6">
        <FlowDiagram
          flow={flow}
          frame={frame}
          label={`Diagram of the expected flow. ${simulation.expectedResults.join('. ')}.`}
          emphasize={false}
        />
      </div>
    </Card>
  ) : null;
}

/** What happened in this moment, with the time that the service has recorded. */
function Caption({ frame, start }: { frame: Frame; start: string }) {
  return (
    <div>
      <p>
        <span className="font-medium">{frame.title}</span>
        {frame.text && <span className="text-muted-foreground"> · {frame.text}</span>}
      </p>
      <p className="text-sm text-muted-foreground tabular-nums">
        {formatElapsed(start, frame.at)} · {frame.source}
      </p>
    </div>
  );
}

const Concept = ({ flow }: { flow: Flow }) =>
  flow.concept ? (
    <p className="mt-1.5 flex max-w-6xl gap-1.5 text-sm text-muted-foreground">
      <InfoIcon className="mt-0.5 size-3.5 shrink-0" aria-hidden="true" />
      <span>Dashed tile: concept. {flow.concept}</span>
    </p>
  ) : null;

/** The same as the picture, for everybody who cannot see it. */
const Sequence = ({ frames, start }: { frames: Frame[]; start: string }) => (
  <ol className="sr-only" aria-label="Steps of the diagram">
    {frames.map(({ title, text, source, at }, index) => (
      <li key={index}>
        {title}. {text} {source}, {formatElapsed(start, at)}.
      </li>
    ))}
  </ol>
);
