import { CheckIcon } from 'lucide-react';
import { Link } from 'react-router';

import { Card, CardHeader } from '@/components/shared/Card';
import { Detail, DetailList } from '@/components/shared/DetailList';
import { MoneyDisplay } from '@/components/shared/MoneyDisplay';
import { formatDateTime } from '@/lib/dates';

import type { Simulation } from '../api';
import { RunStatusBadge } from '../RunStatusBadge';
import { explain } from '../scenarios';
import { formatDuration } from '../status';
import { runPath } from '../useStartSimulation';

type ScenarioSetupProps = { simulation: Simulation; showLatest?: boolean };

export function ScenarioSetup({ simulation, showLatest = false }: ScenarioSetupProps) {
  const { concept, services, expectedResults, initialBalance, amount, requests, payments, latestRun } =
    simulation;
  const explanation = explain(simulation.id);
  return (
    <div className="mb-4.5 grid items-start gap-4.5 lg:grid-cols-2">
      <Card aria-labelledby="scenario-title">
        <CardHeader title="Scenario" id="scenario-title" />
        <div className="space-y-4 border-t px-4 py-4.5 sm:px-6">
          {explanation && (
            <div>
              <h3 className="font-medium">Business problem</h3>
              <p className="mt-0.5 text-muted-foreground">{explanation.problem}</p>
            </div>
          )}
          <div>
            <h3 className="font-medium">Expected result</h3>
            <ul className="mt-1 space-y-1">
              {expectedResults.map((result) => (
                <li key={result} className="flex gap-2 text-muted-foreground">
                  <CheckIcon className="mt-1 size-3.5 shrink-0" aria-hidden="true" /> {result}
                </li>
              ))}
            </ul>
          </div>
        </div>
      </Card>
      <Card aria-labelledby="setup-title">
        <CardHeader title="Setup" id="setup-title" description="Preconfigured simulation parameters" />
        <DetailList className="border-t px-4 sm:px-6">
          {showLatest && latestRun && (
            <Detail label="Last run">
              <Link
                to={runPath(latestRun)}
                className="focus-ring inline-flex flex-wrap items-center justify-end gap-2 rounded-sm hover:text-brand-text"
              >
                {formatDateTime(latestRun.createdAt)} <RunStatusBadge status={latestRun.status} />
              </Link>
            </Detail>
          )}
          {initialBalance === null ? (
            <Detail label="Examined records">Your workspace and your simulations</Detail>
          ) : (
            <>
              <Detail label="Paying account">
                <span>
                  A new one with <MoneyDisplay amount={initialBalance} className="font-medium" />
                </span>
              </Detail>
              <Detail label="Receiving account">
                <span>
                  A new one with <MoneyDisplay amount="0.00" className="font-medium" />
                </span>
              </Detail>
            </>
          )}
          {amount !== null && (
            <Detail label="Amount">
              <MoneyDisplay amount={amount} className="font-medium" />
            </Detail>
          )}
          {requests > 0 && <Detail label="Requests">{String(requests)}</Detail>}
          <Detail label="Used from your 100 payments">{String(payments)}</Detail>
          {explanation && <Detail label="Financial impact">{explanation.impact}</Detail>}
          <Detail label="Concept">{concept}</Detail>
          <Detail label="Services">{services.join(', ')}</Detail>
          <Detail label="Typical duration">About {formatDuration(simulation.typicalDurationMs)}</Detail>
        </DetailList>
      </Card>
    </div>
  );
}
