import {
  CircleCheckIcon,
  CircleDashedIcon,
  CircleHelpIcon,
  CircleXIcon,
  type LucideIcon,
} from 'lucide-react';

import { Fragment } from 'react';

import { Card, CardHeader } from '@/components/shared/Card';
import { StatusBadge } from '@/components/shared/StatusBadge';
import { cn } from '@/lib/utils';

import type { Run, Simulation } from '../api';
import { countChecks } from '../evidence/findings';
import { type Check, describeCheck, describeValue, splitScope } from '../evidence/wording';
import { describeRunStatus, isFinished } from '../status';

const OUTCOMES: Record<Check['outcome'], { icon: LucideIcon; label: string; colour: string }> = {
  CONFIRMED: { icon: CircleCheckIcon, label: 'Passed', colour: 'text-success-text' },
  CONTRADICTED: { icon: CircleXIcon, label: 'Failed', colour: 'text-destructive-text' },
  // The service compares nothing if it could not read the actual value.
  NOT_VERIFIED: { icon: CircleHelpIcon, label: 'Unavailable', colour: 'text-warning-text' },
};

/** What should have happened, and what the services say. */
export function VerificationChecks({ run, simulation }: { run: Run; simulation: Simulation }) {
  const { expectations, notes } = run.evidence;
  const { passed, unknown, total } = countChecks(run);
  const { label, tone } = describeRunStatus(run.status);
  return (
    <Card aria-labelledby="checks-title" className="@container overflow-hidden">
      <CardHeader
        title="Verification checks"
        id="checks-title"
        description={
          total > 0
            ? `${passed} of ${total} checks passed`
            : isFinished(run.status)
              ? 'No check could be carried out'
              : 'Carried out after the scenario, with the records of the services'
        }
      >
        {total > 0 && <StatusBadge tone={tone}>{label}</StatusBadge>}
      </CardHeader>
      {total > 0 ? (
        <CheckTable checks={expectations} />
      ) : (
        !isFinished(run.status) && <PendingChecks expected={simulation.expectedResults} />
      )}
      {unknown > 0 && (
        <p className="border-t px-4 py-3 text-sm text-warning-text sm:px-6">
          {unknown === 1 ? 'One value' : `${unknown} values`} could not be read. Such a check has neither
          passed nor failed.
        </p>
      )}
      {notes.length > 0 && (
        <ul className="space-y-1.5 border-t px-4 py-3.5 text-sm text-muted-foreground sm:px-6">
          {notes.map((note) => (
            <li key={note}>{note}</li>
          ))}
        </ul>
      )}
    </Card>
  );
}

// In a narrow card, each row becomes two lines. The roles keep it a table for screen readers.
const ROW = 'flex flex-wrap gap-x-5 px-4 sm:px-6 @xl:table-row';
const CELL = 'text-left align-top @xl:px-2 @xl:py-2.5 @xl:first:pl-6 @xl:last:pr-6';

function CheckTable({ checks }: { checks: Check[] }) {
  const scopes = [...new Set(checks.map(({ title }) => splitScope(title).scope))];
  return (
    <table role="table" className="block w-full border-t text-sm @xl:table">
      <caption className="sr-only">Expected and actual results</caption>
      <thead role="rowgroup" className="sr-only @xl:not-sr-only @xl:table-header-group">
        <tr role="row" className="border-b bg-muted text-subtle-foreground">
          {['Check', 'Expected', 'Actual', 'Status'].map((column) => (
            <th
              key={column}
              role="columnheader"
              scope="col"
              className="h-10 px-2 text-left font-medium first:pl-6 last:pr-6"
            >
              {column}
            </th>
          ))}
        </tr>
      </thead>
      {scopes.map((scope) => (
        <tbody
          key={scope}
          role="rowgroup"
          className="block divide-y border-b last:border-b-0 @xl:table-row-group"
        >
          {scope && (
            <tr role="row" className="block bg-muted/60 px-4 py-2 sm:px-6 @xl:table-row">
              <th
                role="rowheader"
                scope="rowgroup"
                colSpan={4}
                className="text-left font-medium @xl:px-6 @xl:py-2"
              >
                {scope}
              </th>
            </tr>
          )}
          {checks
            .filter(({ title }) => splitScope(title).scope === scope)
            .map((check) => (
              <CheckRow key={check.title} check={check} />
            ))}
        </tbody>
      ))}
    </table>
  );
}

function CheckRow({ check: { title, expected, actual, outcome } }: { check: Check }) {
  const { icon: Icon, label, colour } = OUTCOMES[outcome];
  const failed = outcome === 'CONTRADICTED';
  return (
    <tr
      role="row"
      data-outcome={outcome}
      className={cn(ROW, 'py-2.5 @xl:py-0', failed && 'bg-destructive-tint')}
    >
      <th role="rowheader" scope="row" className={cn(CELL, 'flex-1 basis-[calc(100%-8.5rem)] font-medium')}>
        {describeCheck(splitScope(title).name)}
        {failed && (
          <span className="mt-0.5 block font-normal text-destructive-text">
            The services recorded {describeValue(actual)} where {describeValue(expected)} was expected. The
            execution timeline and the technical references name the records.
          </span>
        )}
      </th>
      <Value name="Expected">{describeValue(expected)}</Value>
      <Value
        name="Actual"
        className={cn(
          '@max-xl:col-span-2',
          failed ? 'font-semibold text-destructive-text' : 'text-foreground',
        )}
      >
        {outcome === 'NOT_VERIFIED' ? '—' : describeValue(actual)}
      </Value>
      <td role="cell" className={cn(CELL, 'whitespace-nowrap @max-xl:order-1')}>
        <span className={cn('inline-flex items-center gap-1.5 font-medium', colour)}>
          <Icon className="size-4 shrink-0" aria-hidden="true" /> {label}
        </span>
      </td>
    </tr>
  );
}

type ValueProps = { name: string; children: string; className?: string };

const Value = ({ name, children, className }: ValueProps) => (
  <td
    role="cell"
    className={cn(CELL, 'wrap-break-word text-muted-foreground tabular-nums @max-xl:order-2', className)}
  >
    <span aria-hidden="true" className="font-normal text-muted-foreground @xl:hidden">
      {name}{' '}
    </span>
    {/* A long code such as PENDING_CONFIRMATION can continue on the next line. */}
    {children.split(/(?<=_)/).map((part, index) => (
      <Fragment key={index}>
        {index > 0 && <wbr />}
        {part}
      </Fragment>
    ))}
  </td>
);

/** What the definition of the scenario promises. Nothing of it has been checked. */
const PendingChecks = ({ expected }: { expected: string[] }) => (
  <ul aria-label="Pending checks" className="divide-y border-t text-sm">
    {expected.map((result) => (
      <li key={result} className="flex justify-between gap-4 px-4 py-2.5 sm:px-6">
        {result}
        <span className="inline-flex shrink-0 items-center gap-1.5 self-start text-muted-foreground">
          <CircleDashedIcon className="size-4" aria-hidden="true" /> Pending
        </span>
      </li>
    ))}
  </ul>
);
