import { Card, CardHeader } from '@/components/shared/Card';
import { StatusBadge } from '@/components/shared/StatusBadge';

import type { Run } from '../api';
import { countChecks, describeChecks } from '../evidence/findings';
import { describeCheck, describeValue } from '../evidence/wording';
import { describeRunStatus, isFinished } from '../status';
import { EngineeringTakeaway } from './EngineeringTakeaway';
import { TabLink } from './SimulationTabs';

/** The number of checks that have passed, and every one that has not. */
export function VerificationSummary({ run }: { run: Run }) {
  const { label, tone, text } = describeRunStatus(run.status);
  const finished = isFinished(run.status);
  const { unknown } = countChecks(run);
  const failed = run.evidence.expectations.filter(({ outcome }) => outcome === 'CONTRADICTED');
  const checks = describeChecks(run);
  return (
    <Card aria-labelledby="verification-title" className="flex flex-col overflow-hidden">
      <CardHeader title="Verification" id="verification-title">
        {checks && <StatusBadge tone={tone}>{label}</StatusBadge>}
      </CardHeader>
      <div className="flex-1 border-t px-4 py-4 sm:px-6">
        <p className="text-lg font-semibold tracking-[-0.02em] tabular-nums">
          {checks ?? (finished ? 'No check could be carried out' : 'Not verified yet')}
        </p>
        <p className="mt-0.5 text-muted-foreground">
          {finished ? text : 'The checks follow after the scenario. They read the records of the services.'}
        </p>
        {failed.length > 0 && (
          <ul className="mt-3 space-y-1 text-destructive-text">
            {failed.map(({ title, expected, actual }) => (
              <li key={title}>
                {describeCheck(title)}: expected {describeValue(expected)}, actual {describeValue(actual)}
              </li>
            ))}
          </ul>
        )}
        {unknown > 0 && (
          <p className="mt-3 text-warning-text">
            {unknown} {unknown === 1 ? 'value' : 'values'} could not be read.
          </p>
        )}
      </div>
      <EngineeringTakeaway scenario={run.scenarioId} />
      <div className="border-t px-4 py-3 text-sm sm:px-6">
        <TabLink tab="details">View all checks and references</TabLink>
      </div>
    </Card>
  );
}
