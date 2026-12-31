import { useQuery } from '@tanstack/react-query';
import type { ReactNode } from 'react';

import { Card, CardHeader } from '@/components/shared/Card';
import { Detail, DetailList } from '@/components/shared/DetailList';
import { ErrorState } from '@/components/shared/ErrorState';
import { LoadingPage } from '@/components/shared/LoadingSkeleton';
import { MoneyDisplay } from '@/components/shared/MoneyDisplay';
import { Notice } from '@/components/shared/Notice';
import { PageHeader } from '@/components/shared/PageHeader';
import { Statistic } from '@/components/shared/Statistic';
import { formatExactTime } from '@/lib/dates';

import { type Amounts, reconciliationQuery, type ReconciliationSummary } from './api';
import { describeResult, judge } from './verdict';

export function ReconciliationPage() {
  const { data, error, refetch, isFetching } = useQuery(reconciliationQuery);
  return (
    <>
      <PageHeader
        title="Reconciliation"
        description="Compares every payment with the ledger to prove that both tell the same story."
      />
      {data ? (
        <Summary summary={data} />
      ) : error ? (
        <Card>
          <ErrorState
            title="The summary could not be loaded"
            error={error}
            onRetry={() => void refetch()}
            retrying={isFetching}
          />
        </Card>
      ) : (
        <LoadingPage />
      )}
    </>
  );
}

const count = (value: number) => value.toLocaleString('en-US');

function Summary({ summary }: { summary: ReconciliationSummary }) {
  const verdict = judge(summary);
  return (
    <>
      <Notice kind={verdict.kind} title={verdict.title} className="mb-5">
        <p>{verdict.text}</p>
      </Notice>

      <section
        aria-label="Examined records"
        className="mb-4.5 grid grid-cols-2 gap-3 sm:gap-4.5 lg:grid-cols-4"
      >
        <Statistic label="Payments examined" note={`${count(summary.matchedPayments)} match the ledger`}>
          {count(summary.paymentsExamined)}
        </Statistic>
        <Statistic
          label="Ledger transactions examined"
          note={`${count(summary.matchedReversals)} matched ${summary.matchedReversals === 1 ? 'reversal' : 'reversals'}`}
        >
          {count(summary.ledgerTransactionsExamined)}
        </Statistic>
        <Statistic label="No counterpart expected" note="Such as deposits and declined payments">
          {count(summary.expectedWithoutCounterpart)}
        </Statistic>
        <Statistic label="Pending verification" note="New, changed or unfinished records">
          {count(summary.pendingVerification)}
        </Statistic>
      </section>

      <div className="mb-4.5 grid gap-4.5 lg:grid-cols-2">
        <Card aria-labelledby="open-title">
          <CardHeader
            title="Open findings"
            id="open-title"
            description="The two kinds are counted separately and must not be added up."
          />
          <div className="divide-y border-t">
            <Finding
              label="Confirmed discrepancies"
              number={summary.confirmedDiscrepancies}
              amounts={summary.amountsUnderInvestigation}
              amountLabel="Under investigation"
            >
              Payments and ledger are both known, and they disagree.
              {summary.highSeverityFindings > 0 &&
                ` ${count(summary.highSeverityFindings)} of them have a high severity.`}
            </Finding>
            <Finding
              label="Inconclusive records"
              number={summary.inconclusiveRecords}
              amounts={summary.inconclusiveAmounts}
              amountLabel="Unknown whether it moved"
            >
              The evidence is missing or contradicts itself, so nothing can be said about them.
            </Finding>
          </div>
        </Card>
        <Card aria-labelledby="acknowledged-title">
          <CardHeader
            title="Acknowledged"
            id="acknowledged-title"
            description="An operator has examined and accepted these. They stay visible."
          />
          <div className="divide-y border-t">
            <Finding
              label="Historical exceptions"
              number={summary.acknowledgedExceptions}
              amounts={summary.acknowledgedExceptionAmounts}
              amountLabel="Posted and reversed"
            >
              Transactions without a payment that the ledger has undone completely.
            </Finding>
            <Finding
              label="Test artifacts"
              number={summary.acknowledgedTestArtifacts}
              amounts={summary.acknowledgedTestArtifactAmounts}
              amountLabel="Never moved"
            >
              Records that a test report proves to be from a test run.
            </Finding>
          </div>
        </Card>
      </div>

      <div className="grid gap-4.5 lg:grid-cols-2">
        <Card aria-labelledby="runs-title">
          <CardHeader title="Runs" id="runs-title" />
          <DetailList className="border-t px-4 sm:px-6">
            <Detail label="Latest result">
              {summary.latestRunResult ? describeResult(summary.latestRunResult) : 'None'}
            </Detail>
            <Detail label="Last successful run">{moment(summary.lastSuccessfulRunAt)}</Detail>
            <Detail label="Last complete run">{moment(summary.lastFullRunAt)}</Detail>
            <Detail label="Open cases">{count(summary.openCases)}</Detail>
            <Detail label="Resolved cases">{count(summary.resolvedCases)}</Detail>
            <Detail label="Acknowledged cases">{count(summary.acknowledgedCases)}</Detail>
          </DetailList>
        </Card>
        <Card aria-labelledby="ledger-title">
          <CardHeader title="Ledger" id="ledger-title" />
          {summary.ledger ? (
            <DetailList className="border-t px-4 sm:px-6">
              <Detail label="Balances and journal">
                {summary.ledger.consistent ? 'Consistent' : 'Not consistent'}
              </Detail>
              <Detail label="System funding">
                <MoneyDisplay amount={summary.ledger.systemFunding} className="font-medium" />
              </Detail>
              <Detail label="Customer balances">
                <MoneyDisplay amount={summary.ledger.customerLiabilities} className="font-medium" />
              </Detail>
              <Detail label="Checked">{formatExactTime(summary.ledger.checkedAt)}</Detail>
            </DetailList>
          ) : (
            <p className="border-t px-4 py-5 text-muted-foreground sm:px-6">
              The ledger was not checked yet.
            </p>
          )}
        </Card>
      </div>
    </>
  );
}

const moment = (time: string | null) => (time ? formatExactTime(time) : 'Never');

type FindingProps = {
  label: string;
  number: number;
  amounts: Amounts;
  amountLabel: string;
  children: ReactNode;
};

function Finding({ label, number, amounts, amountLabel, children }: FindingProps) {
  return (
    <div className="px-4 py-4 sm:px-6">
      <div className="flex items-baseline justify-between gap-4">
        <h3 className="font-medium">{label}</h3>
        <span className="text-xl font-bold tabular-nums">{count(number)}</span>
      </div>
      <p className="mt-0.5 text-sm text-muted-foreground">{children}</p>
      {number > 0 &&
        amounts.map(({ currency, amount }) => (
          <p key={currency} className="mt-2 flex justify-between gap-4 text-sm">
            <span className="text-muted-foreground">{amountLabel}</span>
            <span>
              <MoneyDisplay amount={amount} className="font-medium" /> {currency}
            </span>
          </p>
        ))}
    </div>
  );
}
