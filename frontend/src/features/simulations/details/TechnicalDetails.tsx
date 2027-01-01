import { ChevronDownIcon } from 'lucide-react';
import type { ReactNode } from 'react';

import { Card } from '@/components/shared/Card';
import { CopyButton } from '@/components/shared/CopyButton';
import { Detail, DetailList } from '@/components/shared/DetailList';
import { MoneyDisplay } from '@/components/shared/MoneyDisplay';
import { formatPreciseTime } from '@/lib/dates';
import { readable } from '@/lib/text';

import type { Run } from '../api';
import { EXECUTION_TYPES, formatDuration } from '../status';

/** For engineers. It contains references and results, and nothing that could be used for access. */
export function TechnicalDetails({ run, recorded }: { run: Run; recorded: boolean }) {
  const { requests, payments, ledgerTransactions, expectations } = run.evidence;
  const confirmed = expectations.filter(({ outcome }) => outcome === 'CONFIRMED').length;
  const sources = [...new Set(run.steps.map(({ source }) => source))];
  return (
    <Card className="mb-4.5" aria-label="Technical details">
      <details className="group">
        <summary className="focus-ring flex cursor-pointer list-none items-center justify-between rounded-xl px-4 py-4 sm:px-6 [&::-webkit-details-marker]:hidden">
          <h2 className="text-lg leading-6 font-semibold tracking-[-0.02em]">Technical details</h2>
          <ChevronDownIcon
            className="size-5 text-muted-foreground transition-transform group-open:rotate-180"
            aria-hidden="true"
          />
        </summary>
        <DetailList className="border-t px-4 sm:px-6">
          <Detail label="Execution">{EXECUTION_TYPES[run.executionType].label}</Detail>
          <Reference label={recorded ? 'Simulation run ID' : 'Run ID'} value={run.id} />
          <Reference label="Correlation ID" value={run.correlationId} />
          {run.durationMs !== null && <Detail label="Duration">{formatDuration(run.durationMs)}</Detail>}
          <Detail label="Requests">
            {`${requests.length}, of which ${requests.filter(({ duplicate }) => duplicate).length} recognized as duplicates`}
          </Detail>
          <Detail label="Expectations">{`${confirmed} of ${expectations.length} confirmed`}</Detail>
          <Detail label="Evidence from">{sources.join(', ') || 'Nothing yet'}</Detail>
          {run.problem && <Detail label="Problem">{run.problem.code}</Detail>}
        </DetailList>
        {requests.length > 0 && (
          <Records title="Requests">
            {requests.map((request) => (
              <li
                key={`${request.action}-${request.number}`}
                className="flex flex-wrap gap-x-4 gap-y-0.5 py-2"
              >
                <span className="w-32 font-medium">
                  {request.action} {request.number}
                </span>
                <span className="tabular-nums">HTTP {request.httpStatus}</span>
                <span className="tabular-nums">{request.durationMs} ms</span>
                <span className="text-muted-foreground tabular-nums">
                  {formatPreciseTime(request.sentAt)}
                </span>
                {request.duplicate && <span>Duplicate recognized</span>}
                {request.code && <span className="wrap-anywhere">{request.code}</span>}
              </li>
            ))}
          </Records>
        )}
        {payments.length > 0 && (
          <Records title="Payments">
            {payments.map((payment) => (
              <li key={payment.id} className="py-2">
                <p className="flex flex-wrap items-center gap-x-4">
                  <span className="font-medium">{payment.reference}</span>
                  <MoneyDisplay amount={payment.amount} />
                  <span>{readable(payment.status)}</span>
                  {payment.failureCode && <span className="wrap-anywhere">{payment.failureCode}</span>}
                </p>
                <Identifier name="payment ID" value={payment.id} />
              </li>
            ))}
          </Records>
        )}
        {ledgerTransactions.length > 0 && (
          <Records title="Ledger transactions">
            {ledgerTransactions.map((transaction) => (
              <li key={transaction.id} className="py-2">
                <p className="flex flex-wrap items-center gap-x-4">
                  <span className="font-medium">{readable(transaction.type)}</span>
                  <MoneyDisplay amount={transaction.amount} />
                  <span className="text-muted-foreground tabular-nums">
                    {formatPreciseTime(transaction.createdAt)}
                  </span>
                </p>
                <Identifier name="ledger transaction ID" value={transaction.id} />
                {transaction.reversalOf && (
                  <p className="wrap-anywhere text-muted-foreground">Reverses {transaction.reversalOf}</p>
                )}
              </li>
            ))}
          </Records>
        )}
      </details>
    </Card>
  );
}

function Reference({ label, value }: { label: string; value: string | null }) {
  return (
    <Detail label={label}>
      {value === null ? (
        'None, because this is a recording'
      ) : (
        <>
          <span className="text-sm">{value}</span>
          <CopyButton value={value} label={label} />
        </>
      )}
    </Detail>
  );
}

function Identifier({ name, value }: { name: string; value: string }) {
  return (
    <p className="flex items-center gap-1 text-muted-foreground">
      <span className="min-w-0 wrap-anywhere">{value}</span>
      <CopyButton value={value} label={name} className="size-6" />
    </p>
  );
}

function Records({ title, children }: { title: string; children: ReactNode }) {
  return (
    <div className="border-t px-4 py-4 text-sm sm:px-6">
      <h3 className="mb-1 font-medium">{title}</h3>
      <ul className="divide-y">{children}</ul>
    </div>
  );
}
