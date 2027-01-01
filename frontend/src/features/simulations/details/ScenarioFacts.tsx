import { createElement } from 'react';

import { Card, CardHeader } from '@/components/shared/Card';
import { Detail, DetailList } from '@/components/shared/DetailList';
import { MoneyDisplay } from '@/components/shared/MoneyDisplay';

import type { Simulation } from '../api';
import { iconOfService } from '../flow/icons';

/** The values that a run begins with. They come from the account service, which is also what uses them. */
export function InitialConfiguration({ simulation }: { simulation: Simulation }) {
  const { initialBalance, amount, requests, payments } = simulation;
  return (
    <Card aria-labelledby="configuration-title">
      <CardHeader
        title="Initial configuration"
        id="configuration-title"
        description="Preconfigured simulation parameters"
      />
      <DetailList className="border-t px-4 sm:px-6">
        {initialBalance === null ? (
          <Detail label="Examined records">Your workspace and your simulations</Detail>
        ) : (
          <>
            <Detail label="Paying account">
              <span>
                New, with <MoneyDisplay amount={initialBalance} className="font-medium" />
              </span>
            </Detail>
            <Detail label="Receiving account">
              <span>
                New, with <MoneyDisplay amount="0.00" className="font-medium" />
              </span>
            </Detail>
          </>
        )}
        {amount !== null && (
          <Detail label="Payment amount">
            <MoneyDisplay amount={amount} className="font-medium" />
          </Detail>
        )}
        {requests > 0 && <Detail label="Requests">{String(requests)}</Detail>}
        {payments > 0 && <Detail label="Payments">{String(payments)}</Detail>}
      </DetailList>
    </Card>
  );
}

/** A promise and not a result, so it has no check marks. */
export function ExpectedOutcome({ simulation }: { simulation: Simulation }) {
  return (
    <Card aria-labelledby="outcome-title">
      <CardHeader
        title="Expected outcome"
        id="outcome-title"
        description="What each run is checked against"
      />
      <ul className="list-disc space-y-1.5 border-t py-4 pr-4 pl-8.5 marker:text-muted-foreground sm:pr-6 sm:pl-10.5">
        {simulation.expectedResults.map((result) => (
          <li key={result}>{result}</li>
        ))}
      </ul>
    </Card>
  );
}

export const ServiceList = ({ services }: { services: string[] }) => (
  <ul className="flex flex-wrap gap-2">
    {services.map((service) => (
      <li
        key={service}
        className="inline-flex h-8 items-center gap-2 rounded-lg border px-2.5 text-sm whitespace-nowrap"
      >
        {createElement(iconOfService(service), {
          className: 'size-3.5 text-muted-foreground',
          'aria-hidden': true,
        })}
        {service}
      </li>
    ))}
  </ul>
);
