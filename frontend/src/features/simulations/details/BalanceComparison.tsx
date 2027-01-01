import { Card, CardHeader } from '@/components/shared/Card';
import { Detail, DetailList } from '@/components/shared/DetailList';
import { MoneyDisplay } from '@/components/shared/MoneyDisplay';
import { formatMoney, fromCents, sumMoney, toCents } from '@/lib/money';
import { cn } from '@/lib/utils';

import type { Run } from '../api';

/** What the ledger has reported before and after. */
export function BalanceComparison({ run }: { run: Run }) {
  const { balances, ledgerTransactions: postings, source, destination } = run.evidence;
  const [first] = balances;
  const last = balances.at(-1);
  if (!first || !last) {
    return null;
  }
  const complete = balances.length > 1;
  const sourceChange = fromCents(toCents(last.source) - toCents(first.source));
  const destinationChange = fromCents(toCents(last.destination) - toCents(first.destination));
  return (
    <Card aria-labelledby="balances-title">
      <CardHeader title="Balances" id="balances-title" />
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
              <th scope="row" className="h-11 pr-2 pl-4 font-normal text-muted-foreground sm:pl-6">
                {moment}
              </th>
              <td className="px-2 text-right">
                <MoneyDisplay amount={paying} className="font-medium" />
              </td>
              <td className="pr-4 pl-2 text-right sm:pr-6">
                <MoneyDisplay amount={receiving} className="font-medium" />
              </td>
            </tr>
          ))}
          {complete && (
            <tr className="bg-muted">
              <th scope="row" className="h-11 pr-2 pl-4 font-medium sm:pl-6">
                Net change
              </th>
              <td className="px-2 text-right">
                <Change amount={sourceChange} />
              </td>
              <td className="pr-4 pl-2 text-right sm:pr-6">
                <Change amount={destinationChange} />
              </td>
            </tr>
          )}
        </tbody>
      </table>
      {complete && (
        <DetailList className="border-t px-4 text-sm sm:px-6">
          <Detail label="Total effect on both accounts">
            <Change amount={sumMoney([sourceChange, destinationChange])} />
          </Detail>
          <Detail label="Ledger postings">
            {postings.length === 0
              ? 'None'
              : `${postings.length}${postings.length > 1 ? ', each' : ''} with one debit and one credit (${formatMoney(
                  sumMoney(postings.map(({ amount }) => amount)),
                )})`}
          </Detail>
        </DetailList>
      )}
    </Card>
  );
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

function Change({ amount }: { amount: string }) {
  const sign = toCents(amount) > 0n ? '+' : '';
  return (
    <span className="font-semibold whitespace-nowrap tabular-nums">
      {sign}
      {formatMoney(amount)}
    </span>
  );
}
