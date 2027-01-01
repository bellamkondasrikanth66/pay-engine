import { LightbulbIcon } from 'lucide-react';

import { explain } from '../scenarios';

/** What can be learned from a scenario, in one or two sentences. */
export function EngineeringTakeaway({ scenario }: { scenario: string }) {
  const explanation = explain(scenario);
  return explanation ? (
    <div className="flex gap-3 border-t bg-brand-tint/50 px-4 py-4 sm:px-6">
      <LightbulbIcon className="mt-0.5 size-4.5 shrink-0 text-brand-text" aria-hidden="true" />
      <div>
        <h3 className="font-medium">Engineering takeaway</h3>
        <p className="mt-0.5 text-pretty">{explanation.takeaway}</p>
      </div>
    </div>
  ) : null;
}
