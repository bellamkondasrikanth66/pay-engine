import type { Run, Simulation } from '../api';
import { SimulationFlow } from '../flow/SimulationFlow';
import { BalanceComparison } from './BalanceComparison';
import { ExpectationList } from './ExpectationList';
import { ResultSummary } from './ResultSummary';
import { RunTimeline } from './RunTimeline';
import { ScenarioExplanation } from './ScenarioExplanation';
import { SimulationTabs } from './SimulationTabs';
import { TechnicalDetails } from './TechnicalDetails';

type RunReportProps = { run: Run; simulation: Simulation; title: string; recorded?: boolean };

/** One run: its result at the top, and everything that is known about it in three tabs. */
export function RunReport({ run, simulation, title, recorded = false }: RunReportProps) {
  const { balances, expectations, notes } = run.evidence;
  return (
    <section aria-label={recorded ? 'Recording' : 'Run'}>
      <ResultSummary run={run} title={title} recorded={recorded} />
      <SimulationTabs
        panels={{
          overview: (
            <div className="grid items-start gap-4.5 lg:grid-cols-2">
              <div className="lg:col-span-2">
                <SimulationFlow run={run} recorded={recorded} />
              </div>
              {balances.length > 0 && <BalanceComparison run={run} />}
              <ExpectationList expectations={expectations} notes={notes} />
            </div>
          ),
          details: (
            <>
              <RunTimeline run={run} />
              <TechnicalDetails run={run} recorded={recorded} />
            </>
          ),
          explanation: <ScenarioExplanation simulation={simulation} />,
        }}
      />
    </section>
  );
}
