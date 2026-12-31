import { useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useSearchParams } from 'react-router';

import { Card, CardHeader } from '@/components/shared/Card';
import { DateRangeSelector } from '@/components/shared/DateRangeSelector';
import { EmptyState } from '@/components/shared/EmptyState';
import { ErrorState } from '@/components/shared/ErrorState';
import { LoadingPage } from '@/components/shared/LoadingSkeleton';
import { MoneyDisplay } from '@/components/shared/MoneyDisplay';
import { Notice } from '@/components/shared/Notice';
import { PageHeader } from '@/components/shared/PageHeader';
import { Statistic } from '@/components/shared/Statistic';
import { useToday } from '@/hooks/useToday';
import { rangeFromParams, rangeToParams } from '@/lib/dateRange';
import { cn } from '@/lib/utils';

import { AlertList } from './AlertList';
import type { FraudSummary } from './api';
import { fraudSummaryQuery } from './queries';
import { DECISIONS, describeRule } from './rules';

export function FraudPage() {
  const [params, setParams] = useSearchParams();
  const today = useToday();
  // eslint-disable-next-line react-hooks/exhaustive-deps -- a new day moves the range
  const range = useMemo(() => rangeFromParams(params), [params, today]);
  const { data, error, refetch, isFetching, isPlaceholderData } = useQuery(fraudSummaryQuery(range));

  return (
    <>
      <PageHeader
        title="Fraud Monitor"
        description="How the screening rules judged the payments of a period."
      >
        <DateRangeSelector value={range} onChange={(next) => setParams(rangeToParams(next))} />
      </PageHeader>
      <Notice className="mb-5" title="Simulated screening">
        <p>
          Fixed rules assess every payment of this sandbox. A held or blocked payment only matched a rule. It
          was not proven to be fraud, so the amounts are not losses that were prevented.
        </p>
      </Notice>
      {data ? (
        <div
          className={cn('transition-opacity', isPlaceholderData && 'opacity-60')}
          aria-busy={isPlaceholderData}
        >
          <Statistics summary={data} />
        </div>
      ) : error ? (
        <Card className="mb-4.5">
          <ErrorState
            title="The statistics could not be loaded"
            error={error}
            onRetry={() => void refetch()}
            retrying={isFetching}
          />
        </Card>
      ) : (
        <LoadingPage />
      )}
      <AlertList range={range} />
    </>
  );
}

function Statistics({ summary }: { summary: FraudSummary }) {
  const count = (value: number) => value.toLocaleString('en-US');
  const counts: Record<string, number> = {
    ALLOW: summary.allowedPayments,
    REVIEW: summary.reviewPayments,
    BLOCK: summary.blockedPayments,
  };
  const most = Math.max(...summary.mostTriggeredRules.map(({ triggered }) => triggered), 1);

  return (
    <>
      <div className="mb-4.5 grid grid-cols-2 gap-3 sm:gap-4.5 lg:grid-cols-4">
        <Statistic label="Assessments" note={`${count(summary.highRiskPayments)} with high risk`}>
          {count(summary.totalAssessments)}
        </Statistic>
        <Statistic label="Average risk score" note="From 0 to 100">
          {summary.averageRiskScore === null ? 'None' : summary.averageRiskScore.toFixed(1)}
        </Statistic>
        <Statistic
          label="Held for review"
          note={
            <>
              <MoneyDisplay amount={summary.attemptedAmountHeld} /> attempted
            </>
          }
        >
          {count(summary.reviewPayments)}
        </Statistic>
        <Statistic
          label="Blocked"
          note={
            <>
              <MoneyDisplay amount={summary.attemptedAmountBlocked} /> attempted
            </>
          }
        >
          {count(summary.blockedPayments)}
        </Statistic>
      </div>

      <div className="mb-4.5 grid gap-4.5 lg:grid-cols-2">
        <Card aria-labelledby="decisions-title">
          <CardHeader title="Decisions" id="decisions-title" />
          <div className="border-t p-4 sm:p-6">
            {summary.totalAssessments === 0 ? (
              <EmptyState title="Nothing was assessed" className="py-4" />
            ) : (
              <>
                <div className="flex h-3 gap-0.5 overflow-hidden rounded-full" aria-hidden="true">
                  {DECISIONS.filter(({ key }) => counts[key]).map(({ key, colour }) => (
                    <div
                      key={key}
                      className="min-w-1"
                      style={{ flexGrow: counts[key], background: colour }}
                    />
                  ))}
                </div>
                <ul className="mt-5 space-y-3">
                  {DECISIONS.map(({ key, label, colour }) => (
                    <li key={key} className="flex items-center">
                      <span
                        aria-hidden="true"
                        className="mr-2.5 size-2.5 rounded-full"
                        style={{ background: colour }}
                      />
                      {label}
                      <span className="ml-auto font-semibold tabular-nums">{count(counts[key] ?? 0)}</span>
                      <span className="w-16 text-right text-sm text-muted-foreground tabular-nums">
                        {(summary.decisionDistribution[key] ?? 0).toFixed(1)}%
                      </span>
                    </li>
                  ))}
                </ul>
              </>
            )}
          </div>
        </Card>
        <Card aria-labelledby="rules-title">
          <CardHeader title="Triggered rules" id="rules-title" />
          <div className="border-t p-4 sm:p-6">
            {summary.mostTriggeredRules.length === 0 ? (
              <EmptyState title="No rule was triggered" className="py-4" />
            ) : (
              <ul className="space-y-3.5">
                {summary.mostTriggeredRules.map(({ ruleCode, triggered }) => (
                  <li key={ruleCode}>
                    <span className="flex justify-between gap-4">
                      {describeRule(ruleCode)}
                      <span className="font-semibold tabular-nums">{count(triggered)}</span>
                    </span>
                    <span aria-hidden="true" className="mt-1.5 block h-1.5 rounded-full bg-muted">
                      <span
                        className="block h-full rounded-full bg-(--chart-1)"
                        style={{ width: `${(triggered / most) * 100}%` }}
                      />
                    </span>
                  </li>
                ))}
              </ul>
            )}
          </div>
        </Card>
      </div>
    </>
  );
}
