import { ExternalLinkIcon } from 'lucide-react';

import { Card, CardHeader } from '@/components/shared/Card';
import { REPOSITORY_URL } from '@/features/session/text';

import type { Simulation } from '../api';
import { explain } from '../scenarios';
import { EngineeringTakeaway } from './EngineeringTakeaway';
import { ExpectedOutcome, InitialConfiguration, ServiceList } from './ScenarioFacts';

/** The same for every run: the problem, the idea behind the solution, and where it is implemented. */
export function ScenarioExplanation({ simulation }: { simulation: Simulation }) {
  const { id, services } = simulation;
  const explanation = explain(id);
  return (
    <div className="grid grid-cols-1 items-start gap-4.5 lg:grid-cols-[3fr_2fr]">
      <div className="grid grid-cols-1 gap-4.5">
        {explanation && (
          <Card aria-labelledby="explanation-title" className="overflow-hidden">
            <CardHeader title="How it works" id="explanation-title" />
            <div className="space-y-5 border-t px-4 py-4.5 sm:px-6">
              <Part title="Business problem">{explanation.problem}</Part>
              <Part title="Why it occurs">{explanation.why}</Part>
              <Part title="Engineering concept">{explanation.pattern}</Part>
              <Part title="How PayEngine handles it">{explanation.how}</Part>
              <Part title="Without this protection">{explanation.without}</Part>
            </div>
            <EngineeringTakeaway scenario={id} />
          </Card>
        )}
        <Card aria-labelledby="implementation-title">
          <CardHeader title="Technical implementation" id="implementation-title" />
          {explanation && (
            <ul className="list-disc space-y-1.5 border-t py-4 pr-4 pl-8.5 marker:text-muted-foreground sm:pr-6 sm:pl-10.5">
              {explanation.implementation.map((mechanism) => (
                <li key={mechanism}>{mechanism}</li>
              ))}
            </ul>
          )}
          <div className="border-t px-4 py-4 sm:px-6">
            <h3 className="mb-2 font-medium">Relevant services</h3>
            <ServiceList services={services} />
          </div>
          {explanation && (
            <div className="border-t px-4 py-4 sm:px-6">
              <h3 className="mb-1.5 font-medium">Documentation</h3>
              <ul className="flex flex-wrap gap-x-6 gap-y-2">
                {explanation.documents.map(([path, title]) => (
                  <li key={path}>
                    <a
                      href={`${REPOSITORY_URL}/blob/main/${path}`}
                      target="_blank"
                      rel="noreferrer"
                      className="focus-ring inline-flex items-center gap-1.5 rounded-sm font-medium text-brand-text hover:underline"
                    >
                      {title} <ExternalLinkIcon className="size-3.5" aria-hidden="true" />
                      <span className="sr-only">(opens GitHub)</span>
                    </a>
                  </li>
                ))}
              </ul>
            </div>
          )}
        </Card>
      </div>
      <div className="grid grid-cols-1 gap-4.5">
        <InitialConfiguration simulation={simulation} />
        <ExpectedOutcome simulation={simulation} />
      </div>
    </div>
  );
}

const Part = ({ title, children }: { title: string; children: string }) => (
  <div className="max-w-3xl">
    <h3 className="font-medium">{title}</h3>
    <p className="mt-0.5 text-pretty text-subtle-foreground">{children}</p>
  </div>
);
