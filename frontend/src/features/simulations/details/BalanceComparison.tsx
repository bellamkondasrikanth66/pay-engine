import { ArrowDownIcon, ArrowUpIcon, ScaleIcon, TriangleAlertIcon } from 'lucide-react';

import { Card, CardHeader } from '@/components/shared/Card';
import { MoneyDisplay } from '@/components/shared/MoneyDisplay';
import { formatMoney, sumMoney, toCents } from '@/lib/money';
import { cn } from '@/lib/utils';

import type { Run } from '../api';
import { balanceEffect, type BalanceEffect, countPostings, totalOfBalances } from '../evidence/findings';
import { capitalize, describeMoment, inWords } from '../evidence/wording';

/** What the ledger has reported for both accounts, before and after. */
export function BalanceComparison({ run }: { run: Run }) {
  const { balances, source, destination } = run.evidence;
  const effect = balanceEffect(run);
  return (
    <Card aria-labelledby="balances-title" className="flex flex-col">
      <CardHeader
        title="Balances"
        id="balances-title"
        description="As the Ledger Service has reported them"
      />
      <table className="w-full border-t text-left">
        <caption className="sr-only">Balances before and after</caption>
        <thead>
          <tr className="border-b bg-muted text-sm">
            <th scope="col" className="h-11 pr-2 pl-4 font-medium text-subtle-foreground sm:pl-6">
              Moment
            </th>
            <Party title="Paying account" number={source?.accountNumber} />
            <Party title="Receiving account" number={destination?.accountNumber} last />
          </tr>
        </thead>
        <tbody className="divide-y">
          {balances.map(({ moment, source: paying, destination: receiving }) => (
            <tr key={moment}>
              <th
                scope="row"
                className="h-11 py-1.5 pr-2 pl-4 leading-5 font-normal text-muted-foreground sm:pl-6"
              >
                {describeMoment(moment, balances.length)}
              </th>
              <td className="px-2 text-right">
                <MoneyDisplay amount={paying} className="font-medium" />
              </td>
              <td className="pr-4 pl-2 text-right sm:pr-6">
                <MoneyDisplay amount={receiving} className="font-medium" />
              </td>
            </tr>
          ))}
          {effect && (
            <tr>
              <th scope="row" className="h-12 pr-2 pl-4 font-medium sm:pl-6">
                Net change
              </th>
              <td className="px-2 text-right">
                <Change amount={effect.source} />
              </td>
              <td className="pr-4 pl-2 text-right sm:pr-6">
                <Change amount={effect.destination} />
              </td>
            </tr>
          )}
        </tbody>
      </table>
      {effect && <Conclusion run={run} effect={effect} />}
    </Card>
  );
}

/** Whether money has appeared or disappeared between the two accounts. */
function Conclusion({ run, effect: { totalBefore, totalAfter } }: { run: Run; effect: BalanceEffect }) {
  const stages = run.evidence.balances.length;
  const total = totalOfBalances(run);
  const Icon = total === null ? TriangleAlertIcon : ScaleIcon;
  return (
    <div className="mt-auto flex gap-3 border-t bg-muted/60 px-4 py-3 sm:px-6">
      <Icon
        className={cn('mt-0.5 size-4 shrink-0', total === null ? 'text-destructive' : 'text-success')}
        aria-hidden="true"
      />
      <div>
        <p className="font-medium">
          {total === null ? 'Total balance not preserved' : 'Total balance preserved'}
        </p>
        <p className="text-sm text-muted-foreground tabular-nums">
          Both accounts together:{' '}
          {total === null
            ? `${formatMoney(totalBefore)} before, ${formatMoney(totalAfter)} after.`
            : `${formatMoney(total)} ${stages > 2 ? `at all ${inWords(stages)} stages` : 'before and after'}.`}{' '}
          {describePostings(run)}
        </p>
      </div>
    </div>
  );
}

/** Empty if nobody has asked the ledger. An empty list would look like "none" otherwise. */
function describePostings(run: Run): string {
  const { ledgerTransactions: postings } = run.evidence;
  if (postings.length === 0) {
    return countPostings(run, 'TRANSFER') === 0 ? 'No ledger posting.' : '';
  }
  const amount = formatMoney(sumMoney(postings.map((posting) => posting.amount)));
  if (postings.length === 1) {
    return `One ledger posting of ${amount}, with one debit and one credit.`;
  }
  // The sum of a transfer and its reversal would say nothing.
  const together = new Set(postings.map(({ type }) => type)).size === 1 ? ` of ${amount} together` : '';
  return `${capitalize(inWords(postings.length))} ledger postings${together}, each with one debit and one credit.`;
}

type PartyProps = { title: string; number: string | undefined; last?: boolean };

function Party({ title, number, last = false }: PartyProps) {
  return (
    <th
      scope="col"
      className={cn(
        'py-2 pl-2 text-right font-medium text-subtle-foreground',
        last ? 'pr-4 sm:pr-6' : 'pr-2',
      )}
    >
      {title}
      {number && <span className="hidden text-xs font-normal sm:block">{number}</span>}
    </th>
  );
}

/** Red for a debit, green for a credit. The sign and the arrow say the same without the colour. */
function Change({ amount }: { amount: string }) {
  const cents = toCents(amount);
  const Icon = cents > 0n ? ArrowUpIcon : ArrowDownIcon;
  return (
    <span
      className={cn(
        'inline-flex items-center gap-1 font-semibold whitespace-nowrap tabular-nums',
        cents > 0n ? 'text-success-text' : cents < 0n ? 'text-destructive-text' : 'text-muted-foreground',
      )}
    >
      {cents !== 0n && <Icon className="size-3.5" aria-hidden="true" />}
      {cents > 0n && '+'}
      {formatMoney(amount)}
    </span>
  );
}
