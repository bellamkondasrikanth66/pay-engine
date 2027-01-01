import { ArrowRightIcon, ClockIcon } from 'lucide-react';
import { createElement } from 'react';
import { Link } from 'react-router';

import { Card } from '@/components/shared/Card';
import { Button } from '@/components/ui/button';
import { formatTime } from '@/lib/dates';
import { cn } from '@/lib/utils';

import type { Simulation } from './api';
import { ExecutionLabel } from './ExecutionLabel';
import { RunButton } from './RunButton';
import { RunStatusBadge } from './RunStatusBadge';
import { iconOf, isFeatured } from './scenarios';
import { formatDuration } from './status';
import { runPath } from './useStartSimulation';

export function SimulationCard({ simulation, blocked }: { simulation: Simulation; blocked: boolean }) {
  const { id, title, description, concept, executionType, latestRun, unavailableReason } = simulation;
  const titleId = `simulation-${id}`;
  const featured = isFeatured(id);
  return (
    <Card
      aria-labelledby={titleId}
      className={cn(
        'flex flex-col p-4 transition-colors hover:border-input sm:p-5',
        featured && 'border-primary/35 hover:border-primary/60',
      )}
    >
      <div className="flex items-start gap-3.5">
        <span
          className={cn(
            'flex size-10 shrink-0 items-center justify-center rounded-xl',
            featured ? 'bg-primary text-primary-foreground' : 'bg-brand-tint text-brand-text',
          )}
        >
          {createElement(iconOf(id), { className: 'size-5', strokeWidth: 1.75, 'aria-hidden': true })}
        </span>
        <div className="min-w-0 flex-1">
          <h3 id={titleId} className="leading-5 font-semibold tracking-[-0.01em]">
            <Link to={`/simulations/${id}`} className="focus-ring rounded-sm hover:text-brand-text">
              {title}
            </Link>
          </h3>
          <p className="mt-0.5 text-sm text-muted-foreground">{concept}</p>
        </div>
        {featured && (
          <span className="shrink-0 rounded-md bg-brand-tint px-2 py-0.5 text-xs leading-5 font-medium text-brand-text">
            Featured
          </span>
        )}
      </div>
      <p className="mt-3.5 mb-4 text-pretty">{description}</p>
      <div className="mt-auto flex flex-wrap items-center gap-x-3 gap-y-2">
        <ExecutionLabel type={executionType} />
        <span className="inline-flex items-center gap-1 text-sm text-muted-foreground">
          <ClockIcon className="size-3.5" aria-hidden="true" /> About{' '}
          {formatDuration(simulation.typicalDurationMs)}
        </span>
      </div>
      <div className="mt-3 flex min-h-6.5 items-center gap-2 text-sm text-muted-foreground">
        {unavailableReason ? (
          <p>{unavailableReason}</p>
        ) : latestRun ? (
          <Link
            to={runPath(latestRun)}
            className="focus-ring inline-flex items-center gap-2 rounded-md hover:text-foreground"
          >
            <span>
              Last result <span className="sr-only">of {title}</span>
            </span>
            <RunStatusBadge status={latestRun.status} />
            <span className="tabular-nums">{formatTime(latestRun.createdAt)}</span>
          </Link>
        ) : (
          'No result yet'
        )}
      </div>
      <div className="mt-4 flex flex-wrap items-center justify-between gap-x-3 gap-y-2 border-t pt-4">
        <Button variant="link" size="link" className="text-sm" asChild>
          <Link to={`/simulations/${id}`}>
            <span>
              View scenario<span className="sr-only">: {title}</span>
            </span>
            <ArrowRightIcon aria-hidden="true" />
          </Link>
        </Button>
        <RunButton
          size="sm"
          variant={featured ? 'default' : 'outline'}
          simulation={simulation}
          disabled={blocked || unavailableReason !== null}
        />
      </div>
    </Card>
  );
}
