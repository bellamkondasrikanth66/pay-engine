import { ClockIcon } from 'lucide-react';
import { createElement } from 'react';
import { Link } from 'react-router';

import { Card } from '@/components/shared/Card';
import { formatTime } from '@/lib/dates';

import type { Simulation } from './api';
import { ExecutionLabel } from './ExecutionLabel';
import { RunButton } from './RunButton';
import { RunStatusBadge } from './RunStatusBadge';
import { iconOf } from './scenarios';
import { formatDuration } from './status';
import { runPath } from './useStartSimulation';

export function SimulationCard({ simulation, blocked }: { simulation: Simulation; blocked: boolean }) {
  const { id, title, description, concept, executionType, latestRun, unavailableReason } = simulation;
  const titleId = `simulation-${id}`;
  return (
    <Card aria-labelledby={titleId} className="flex flex-col p-4 sm:p-5">
      <div className="flex items-start gap-3">
        <span className="flex size-9 shrink-0 items-center justify-center rounded-lg bg-brand-tint text-brand-text">
          {createElement(iconOf(id), { className: 'size-4.5', 'aria-hidden': true })}
        </span>
        <div className="min-w-0">
          <h3 id={titleId} className="leading-5 font-semibold tracking-[-0.01em]">
            <Link to={`/simulations/${id}`} className="focus-ring rounded-sm hover:text-brand-text">
              {title}
            </Link>
          </h3>
          <p className="text-sm text-muted-foreground">{concept}</p>
        </div>
      </div>
      <p className="mt-3 text-sm">{description}</p>
      <div className="mt-3 mb-4 flex flex-wrap items-center gap-x-3 gap-y-2">
        <ExecutionLabel type={executionType} />
        <span className="inline-flex items-center gap-1 text-sm text-muted-foreground">
          <ClockIcon className="size-3.5" aria-hidden="true" /> About{' '}
          {formatDuration(simulation.typicalDurationMs)}
        </span>
      </div>
      {unavailableReason && <p className="mb-4 text-sm text-muted-foreground">{unavailableReason}</p>}
      <div className="mt-auto flex flex-wrap items-center justify-between gap-x-3 gap-y-2 border-t pt-3.5">
        <RunButton size="sm" simulation={simulation} disabled={blocked || unavailableReason !== null} />
        {latestRun && (
          <Link
            to={runPath(latestRun)}
            className="focus-ring inline-flex items-center gap-2 rounded-md text-sm text-muted-foreground hover:text-foreground"
          >
            <span>
              <span className="sr-only">Last result of {title}: </span>
              {formatTime(latestRun.createdAt)}
            </span>
            <RunStatusBadge status={latestRun.status} />
          </Link>
        )}
      </div>
    </Card>
  );
}
