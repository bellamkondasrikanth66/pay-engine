import { CircleCheckIcon, CircleHelpIcon, CircleXIcon, type LucideIcon } from 'lucide-react';

import { Card, CardHeader } from '@/components/shared/Card';

import type { Evidence } from '../api';

type Expectation = Evidence['expectations'][number];

const OUTCOMES: Record<Expectation['outcome'], { icon: LucideIcon; label: string; colour: string }> = {
  CONFIRMED: { icon: CircleCheckIcon, label: 'Confirmed', colour: 'text-success' },
  CONTRADICTED: { icon: CircleXIcon, label: 'Contradicted', colour: 'text-destructive' },
  NOT_VERIFIED: { icon: CircleHelpIcon, label: 'Not verified', colour: 'text-warning' },
};

type ExpectationListProps = { expectations: Expectation[]; notes: string[] };

/** What should have happened, and what the services say. */
export function ExpectationList({ expectations, notes }: ExpectationListProps) {
  return (
    <Card aria-labelledby="expectations-title">
      <CardHeader title="Expected and actual" id="expectations-title" />
      {expectations.length === 0 ? (
        <p className="border-t px-4 py-4.5 text-muted-foreground sm:px-6">
          Nothing was compared yet. That happens after the scenario, with the records of the services.
        </p>
      ) : (
        <ul className="divide-y border-t">
          {expectations.map(({ title, expected, actual, outcome }) => {
            const { icon: Icon, label, colour } = OUTCOMES[outcome];
            return (
              <li key={title} className="flex gap-3 px-4 py-2.5 sm:px-6">
                <Icon className={`mt-1 size-4 shrink-0 ${colour}`} aria-hidden="true" />
                <div className="min-w-0">
                  <p className="font-medium">
                    {title} <span className="sr-only">: {label}</span>
                  </p>
                  <p className="text-sm wrap-anywhere text-muted-foreground">
                    Expected <span className="text-foreground">{expected}</span> · Actual{' '}
                    <span className="text-foreground">{actual}</span>
                    {outcome !== 'CONFIRMED' && <span aria-hidden="true"> · {label}</span>}
                  </p>
                </div>
              </li>
            );
          })}
        </ul>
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
