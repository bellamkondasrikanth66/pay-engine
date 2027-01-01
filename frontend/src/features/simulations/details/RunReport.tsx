import { cn } from '@/lib/utils';

import type { Run, Simulation } from '../api';
import { SimulationFlow } from '../flow/SimulationFlow';
import { BalanceComparison } from './BalanceComparison';
import { ResultSummary } from './ResultSummary';
import { RunTimeline } from './RunTimeline';
import { ScenarioExplanation } from './ScenarioExplanation';
import { SimulationTabs } from './SimulationTabs';
import { TechnicalReferences } from './TechnicalReferences';
import { VerificationChecks } from './VerificationChecks';
import { VerificationSummary } from './VerificationSummary';

type RunReportProps = { run: Run; simulation: Simulation; title: string; recorded?: boolean };

/** One run: its result at the top, and everything that is known about it in three tabs. */
export function RunReport({ run, simulation, title, recorded = false }: RunReportProps) {
  const hasBalances = run.evidence.balances.length > 0;
  return (
    <section aria-label={recorded ? 'Recording' : 'Run'}>
      <ResultSummary run={run} title={title} recorded={recorded} />
      <SimulationTabs
        panels={{
          overview: (
            <div className="grid gap-4.5 lg:grid-cols-2">
              <div className="lg:col-span-2">
                <SimulationFlow run={run} recorded={recorded} />
              </div>
              {hasBalances && <BalanceComparison run={run} />}
              <div className={cn('grid', !hasBalances && 'lg:col-span-2')}>
                <VerificationSummary run={run} />
              </div>
            </div>
          ),
          details: (
            <div className="grid items-start gap-4.5 lg:grid-cols-2">
              <RunTimeline run={run} />
              <div className="grid grid-cols-1 gap-4.5">
                <VerificationChecks run={run} simulation={simulation} />
                <TechnicalReferences run={run} />
              </div>
            </div>
          ),
          explanation: <ScenarioExplanation simulation={simulation} />,
        }}
      />
    </section>
  );
}
