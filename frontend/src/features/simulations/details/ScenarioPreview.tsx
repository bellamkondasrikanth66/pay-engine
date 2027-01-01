import { Link } from 'react-router';

import { Card, CardHeader } from '@/components/shared/Card';
import { Detail, DetailList } from '@/components/shared/DetailList';
import { StatusBadge } from '@/components/shared/StatusBadge';
import { formatDateTime } from '@/lib/dates';
import { formatMoney } from '@/lib/money';

import type { Catalog, Simulation } from '../api';
import type { Metric } from '../evidence/results';
import { ExpectedFlow } from '../flow/SimulationFlow';
import { RunStatusBadge } from '../RunStatusBadge';
import { explain } from '../scenarios';
import { formatDuration } from '../status';
import { runPath } from '../useStartSimulation';
import { KeyFigures } from './KeyFigures';
import { ExpectedOutcome, ServiceList } from './ScenarioFacts';

type PreviewProps = { simulation: Simulation; catalog: Catalog };

/** Takes the place of the result as long as there is none. */
export function PreviewSummary({ simulation, catalog }: PreviewProps) {
  return (
    <Card aria-labelledby="preview-title" className="mb-2 overflow-hidden">
      <div className="px-4 py-4 sm:px-6">
        <div className="flex flex-wrap items-center gap-x-3 gap-y-1.5">
          <h2 id="preview-title" className="text-lg leading-6 font-semibold tracking-[-0.02em]">
            Scenario preview
          </h2>
          <StatusBadge tone="neutral">Not executed yet</StatusBadge>
        </div>
        <p className="mt-1 max-w-6xl">{explain(simulation.id)?.problem ?? simulation.description}</p>
      </div>
      <KeyFigures figures={readPlan(simulation, catalog)} missing="Not available" />
    </Card>
  );
}

/** What the run will use. None of it is a result. */
function readPlan(simulation: Simulation, { maxRuns, usedRuns }: Catalog): Metric[] {
  const { initialBalance, amount, requests, typicalDurationMs } = simulation;
  return [
    ...(initialBalance === null
      ? [{ label: 'Access', value: 'Read-only' }]
      : [{ label: 'Initial balance', value: formatMoney(initialBalance) }]),
    ...(amount === null ? [] : [{ label: 'Payment amount', value: formatMoney(amount) }]),
    ...(requests === 0 ? [] : [{ label: 'Requests', value: String(requests) }]),
    { label: 'Estimated duration', value: `About ${formatDuration(typicalDurationMs)}` },
    { label: 'Simulations left', value: `${Math.max(maxRuns - usedRuns, 0)} of ${maxRuns}` },
  ];
}

export function PreviewOverview({ simulation }: { simulation: Simulation }) {
  const { concept, services, payments, latestRun } = simulation;
  const explanation = explain(simulation.id);
  return (
    <div className="grid grid-cols-1 items-start gap-4.5 lg:grid-cols-2">
      <div className="lg:col-span-2">
        <ExpectedFlow simulation={simulation} />
      </div>
      <ExpectedOutcome simulation={simulation} />
      <Card aria-labelledby="run-title">
        <CardHeader title="Before you run it" id="run-title" />
        <DetailList className="border-t px-4 sm:px-6">
          <Detail label="Engineering concept">{concept}</Detail>
          {explanation && <Detail label="Financial impact">{explanation.impact}</Detail>}
          <Detail label="Quota consumption">
            {payments === 0
              ? 'One simulation'
              : `One simulation and ${payments} of the 100 payments of your workspace`}
          </Detail>
          {latestRun && (
            <Detail label="Last run">
              <Link
                to={runPath(latestRun)}
                className="focus-ring inline-flex flex-wrap items-center justify-end gap-2 rounded-sm hover:text-brand-text"
              >
                {formatDateTime(latestRun.createdAt)} <RunStatusBadge status={latestRun.status} />
              </Link>
            </Detail>
          )}
        </DetailList>
        <div className="border-t px-4 py-4 sm:px-6">
          <h3 className="mb-2 text-muted-foreground">Participating services</h3>
          <ServiceList services={services} />
        </div>
      </Card>
    </div>
  );
}
