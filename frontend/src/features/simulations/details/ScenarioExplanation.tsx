import { ExternalLinkIcon } from 'lucide-react';

import { Card, CardHeader } from '@/components/shared/Card';
import { REPOSITORY_URL } from '@/features/session/text';

import type { Simulation } from '../api';
import { explain, type Explanation as ExplanationTexts } from '../scenarios';
import { ScenarioSetup } from './ScenarioSetup';

export function ScenarioExplanation({ simulation }: { simulation: Simulation }) {
  const explanation = explain(simulation.id);
  return (
    <>
      <ScenarioSetup simulation={simulation} />
      {explanation && <Explanation {...explanation} />}
    </>
  );
}

function Explanation({ why, how, pattern, without, documents }: ExplanationTexts) {
  return (
    <Card aria-labelledby="explanation-title">
      <CardHeader title="How it works" id="explanation-title" />
      <div className="grid gap-x-10 gap-y-5 border-t px-4 py-4.5 sm:px-6 md:grid-cols-2">
        <Part title="Why the problem occurs">{why}</Part>
        <Part title="How PayEngine handles it">{how}</Part>
        <Part title="Design pattern">{pattern}</Part>
        <Part title="Without this protection">{without}</Part>
      </div>
      <div className="flex flex-wrap gap-x-6 gap-y-2 border-t px-4 py-3.5 text-sm sm:px-6">
        {documents.map(([path, title]) => (
          <a
            key={path}
            href={`${REPOSITORY_URL}/blob/main/${path}`}
            target="_blank"
            rel="noreferrer"
            className="focus-ring inline-flex items-center gap-1.5 rounded-sm font-medium text-brand-text hover:underline"
          >
            {title} <ExternalLinkIcon className="size-3.5" aria-hidden="true" />
            <span className="sr-only">(opens GitHub)</span>
          </a>
        ))}
      </div>
    </Card>
  );
}

function Part({ title, children }: { title: string; children: string }) {
  return (
    <div>
      <h3 className="font-medium">{title}</h3>
      <p className="mt-0.5 text-muted-foreground">{children}</p>
    </div>
  );
}
