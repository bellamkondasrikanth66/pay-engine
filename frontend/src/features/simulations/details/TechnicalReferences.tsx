import { CheckIcon, CopyIcon } from 'lucide-react';
import type { ReactNode } from 'react';

import { Card, CardHeader } from '@/components/shared/Card';
import { MoneyDisplay } from '@/components/shared/MoneyDisplay';
import { Tooltip } from '@/components/ui/tooltip';
import { useCopy } from '@/hooks/useCopy';
import { formatPreciseTime } from '@/lib/dates';
import { readable } from '@/lib/text';

import type { Run } from '../api';
import { EXECUTION_TYPES, formatDuration } from '../status';

/** For engineers. It contains references and results, and nothing that could be used for access. */
export function TechnicalReferences({ run }: { run: Run }) {
  const { requests, payments, ledgerTransactions } = run.evidence;
  const sources = [...new Set(run.steps.map(({ source }) => source))];
  const duplicates = requests.filter(({ duplicate }) => duplicate).length;
  return (
    <Card aria-labelledby="references-title">
      <CardHeader
        title="Technical references"
        id="references-title"
        description="Identifiers find the same records in the logs and databases of the services"
      />
      <dl className="divide-y border-t px-4 text-sm sm:px-6">
        <Row label="Simulation run ID">
          {run.id === null ? 'None, because this is a recording' : <Reference name="run ID" value={run.id} />}
        </Row>
        <Row label="Correlation ID">
          <Reference name="correlation ID" value={run.correlationId} />
        </Row>
        <Row label="Execution type">{EXECUTION_TYPES[run.executionType].label}</Row>
        {run.durationMs !== null && (
          <Row label="Measured duration">
            {formatDuration(run.durationMs)} ({run.durationMs.toLocaleString('en-US')} ms)
          </Row>
        )}
        {run.problem && <Row label="Problem code">{run.problem.code}</Row>}
        <Row label="Evidence from">{sources.join(', ') || 'Nothing yet'}</Row>
      </dl>
      {requests.length > 0 && (
        <Records
          title="Requests"
          summary={`${requests.length} sent${duplicates > 0 ? `, ${duplicates} recognized as duplicates` : ''}`}
        >
          {requests.map((request) => (
            <li
              key={`${request.action}-${request.number}`}
              className="flex flex-wrap gap-x-4 gap-y-0.5 py-2 tabular-nums"
            >
              <span className="w-20 font-medium">
                {request.action} {request.number}
              </span>
              <span>HTTP {request.httpStatus}</span>
              <span>{request.durationMs} ms</span>
              <span className="text-muted-foreground">{formatPreciseTime(request.sentAt)}</span>
              {request.duplicate && <span>Duplicate recognized</span>}
              {request.code && <code className="wrap-anywhere">{request.code}</code>}
            </li>
          ))}
        </Records>
      )}
      {payments.length > 0 && (
        <Records title="Payments">
          {payments.map((payment) => (
            <li key={payment.id} className="space-y-0.5 py-2.5">
              <p className="flex flex-wrap items-center gap-x-4">
                <Reference name="payment reference" value={payment.reference} />
                <MoneyDisplay amount={payment.amount} />
                <span>{readable(payment.status)}</span>
                {payment.failureCode && <code className="wrap-anywhere">{payment.failureCode}</code>}
              </p>
              <Reference name="payment ID" value={payment.id} quiet />
            </li>
          ))}
        </Records>
      )}
      {ledgerTransactions.length > 0 && (
        <Records title="Ledger transactions">
          {ledgerTransactions.map((transaction) => (
            <li key={transaction.id} className="space-y-0.5 py-2.5">
              <p className="flex flex-wrap items-center gap-x-4">
                <span className="font-medium">{readable(transaction.type)}</span>
                <MoneyDisplay amount={transaction.amount} />
                <span className="text-muted-foreground tabular-nums">
                  {formatPreciseTime(transaction.createdAt)}
                </span>
              </p>
              <Reference name="ledger transaction ID" value={transaction.id} quiet />
              {transaction.reversalOf && (
                <div className="flex flex-wrap items-center gap-x-2 text-muted-foreground">
                  Reverses
                  <Reference name="ID of the reversed transaction" value={transaction.reversalOf} quiet />
                </div>
              )}
            </li>
          ))}
        </Records>
      )}
    </Card>
  );
}

/** An identifier that copies itself. It is shortened only if the space is too small, and the tooltip is not. */
function Reference({ name, value, quiet = false }: { name: string; value: string; quiet?: boolean }) {
  const { copied, copy } = useCopy();
  const Icon = copied ? CheckIcon : CopyIcon;
  return (
    <Tooltip
      content={
        <>
          <span className="font-mono text-[0.8125rem]">{value}</span>
          <span className="block text-muted-foreground">{copied ? 'Copied' : 'Click to copy'}</span>
        </>
      }
    >
      <button
        type="button"
        aria-label={`Copy ${name} ${value}`}
        onClick={() => void copy(value)}
        className="focus-ring -mx-1.5 inline-flex max-w-full min-w-0 items-center gap-1.5 rounded-md px-1.5 py-0.5 text-left transition-colors hover:bg-muted"
      >
        <span
          className={`min-w-0 truncate font-mono text-[0.8125rem] max-sm:break-all max-sm:whitespace-normal ${quiet ? 'text-muted-foreground' : ''}`}
        >
          {value}
        </span>
        <Icon
          className={`size-3.5 shrink-0 ${copied ? 'text-success' : 'text-muted-foreground'}`}
          aria-hidden="true"
        />
        <span role="status" className="sr-only">
          {copied ? 'Copied' : ''}
        </span>
      </button>
    </Tooltip>
  );
}

const Row = ({ label, children }: { label: string; children: ReactNode }) => (
  <div className="gap-4 py-2.5 sm:flex sm:items-center">
    <dt className="shrink-0 text-muted-foreground sm:w-38">{label}</dt>
    <dd className="min-w-0 flex-1">{children}</dd>
  </div>
);

type RecordsProps = { title: string; summary?: string; children: ReactNode };

const Records = ({ title, summary, children }: RecordsProps) => (
  <div className="border-t px-4 pt-3.5 pb-2 text-sm sm:px-6">
    <h3 className="font-medium">
      {title}
      {summary && <span className="ml-2 font-normal text-muted-foreground">{summary}</span>}
    </h3>
    <ul className="divide-y">{children}</ul>
  </div>
);
