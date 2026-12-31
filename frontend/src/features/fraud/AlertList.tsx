import { useQuery } from '@tanstack/react-query';
import { ChevronRightIcon } from 'lucide-react';
import { useState } from 'react';

import { Card, CardHeader } from '@/components/shared/Card';
import { EmptyState } from '@/components/shared/EmptyState';
import { ErrorState } from '@/components/shared/ErrorState';
import { LoadingRows } from '@/components/shared/LoadingSkeleton';
import { Pagination } from '@/components/shared/Pagination';
import { StatusBadge } from '@/components/shared/StatusBadge';
import { type Column, DataTable } from '@/components/tables/DataTable';
import { RowLink } from '@/components/tables/RowLink';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { AccountName } from '@/features/accounts/AccountName';
import type { Account } from '@/features/accounts/api';
import { useAccountsById } from '@/features/accounts/queries';
import { formatDay, formatTime } from '@/lib/dates';
import type { DateRange } from '@/lib/dateRange';

import type { FraudAlert } from './api';
import { alertsQuery } from './queries';
import { describeRule, RULE_CODES } from './rules';

const PAGE_SIZE = 10;

const ALL = 'all';

const NO_ALERTS: FraudAlert[] = [];

export function AlertList({ range }: { range: DateRange }) {
  const [decision, setDecision] = useState(ALL);
  const [rule, setRule] = useState(ALL);
  const [page, setPage] = useState(0);

  const period = `${range.from.getTime()}-${range.to.getTime()}`;
  const [shownPeriod, setShownPeriod] = useState(period);
  if (period !== shownPeriod) {
    setShownPeriod(period);
    setPage(0);
  }

  const { data, error, refetch, isFetching, isPlaceholderData } = useQuery(
    alertsQuery({
      decision: decision === ALL ? undefined : decision,
      ruleCode: rule === ALL ? undefined : rule,
      from: range.from,
      to: range.to,
      page,
      size: PAGE_SIZE,
    }),
  );
  const alerts = data?.content ?? NO_ALERTS;
  const accounts = useAccountsById(alerts.map(({ accountId }) => accountId));

  const choose = (set: (value: string) => void) => (value: string) => {
    set(value);
    setPage(0);
  };

  return (
    <Card aria-labelledby="alerts-title" className="overflow-hidden">
      <CardHeader title="Alerts" id="alerts-title" description="Payments that were held or blocked.">
        <div className="flex flex-wrap gap-3">
          <Select value={decision} onValueChange={choose(setDecision)}>
            <SelectTrigger aria-label="Decision">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value={ALL}>All decisions</SelectItem>
              <SelectItem value="REVIEW">Held for review</SelectItem>
              <SelectItem value="BLOCK">Blocked</SelectItem>
            </SelectContent>
          </Select>
          <Select value={rule} onValueChange={choose(setRule)}>
            <SelectTrigger aria-label="Rule">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value={ALL}>All rules</SelectItem>
              {RULE_CODES.map((code) => (
                <SelectItem key={code} value={code}>
                  {describeRule(code)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </div>
      </CardHeader>
      {data ? (
        alerts.length > 0 ? (
          <>
            <DataTable
              caption="Fraud alerts, newest first"
              columns={createColumns(accounts)}
              rows={alerts}
              rowKey={({ id }) => id}
              stale={isPlaceholderData}
              renderCard={(alert) => (
                <div className="space-y-1">
                  <div className="flex items-start justify-between gap-4">
                    <PaymentLink alert={alert} account={accounts.get(alert.accountId)} />
                    <SeverityBadge severity={alert.severity} />
                  </div>
                  <p className="text-sm text-muted-foreground">{alert.reason}</p>
                  <p className="text-sm text-muted-foreground">
                    Risk score {alert.riskScore} · {formatDay(alert.createdAt)}, {formatTime(alert.createdAt)}
                  </p>
                </div>
              )}
            />
            <Pagination {...data} label="alerts" onPageChange={setPage} />
          </>
        ) : (
          <EmptyState title="No alerts" className="border-t">
            No payment of this period was held or blocked
            {decision !== ALL || rule !== ALL ? ' with these filters' : ''}.
          </EmptyState>
        )
      ) : error ? (
        <ErrorState
          title="Alerts could not be loaded"
          error={error}
          onRetry={() => void refetch()}
          retrying={isFetching}
          className="border-t"
        />
      ) : (
        <LoadingRows rows={5} />
      )}
    </Card>
  );
}

/** Held payments always have a medium severity, and blocked ones a high severity. */
function SeverityBadge({ severity }: { severity: string }) {
  return severity === 'HIGH' ? (
    <StatusBadge tone="error">Blocked</StatusBadge>
  ) : (
    <StatusBadge tone="warning">Held</StatusBadge>
  );
}

function PaymentLink({ alert, account }: { alert: FraudAlert; account: Account | undefined }) {
  return (
    <RowLink to={`/payments/${alert.paymentId}`} className="font-medium">
      <AccountName id={alert.accountId} account={account} />
      <span className="sr-only">, show payment</span>
    </RowLink>
  );
}

function createColumns(accounts: Map<string, Account>): Column<FraudAlert>[] {
  return [
    {
      id: 'payer',
      header: 'Payer',
      cell: ({ row }) => <PaymentLink alert={row.original} account={accounts.get(row.original.accountId)} />,
    },
    {
      id: 'decision',
      header: 'Decision',
      cell: ({ row }) => <SeverityBadge severity={row.original.severity} />,
    },
    {
      id: 'score',
      header: 'Risk score',
      cell: ({ row }) => <span className="tabular-nums">{row.original.riskScore}</span>,
    },
    {
      id: 'reason',
      header: 'Reason',
      cell: ({ row }) => <span className="block py-2.5 text-sm">{row.original.reason}</span>,
    },
    {
      id: 'date',
      header: 'Date',
      cell: ({ row }) => (
        <span className="whitespace-nowrap">
          {formatDay(row.original.createdAt)}
          <span className="ml-2 text-sm text-muted-foreground">{formatTime(row.original.createdAt)}</span>
        </span>
      ),
    },
    {
      id: 'open',
      header: () => <span className="sr-only">Details</span>,
      cell: () => <ChevronRightIcon className="ml-auto size-4 text-muted-foreground" aria-hidden="true" />,
      meta: { className: 'w-14' },
    },
  ];
}
