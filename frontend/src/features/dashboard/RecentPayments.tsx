import { useState } from 'react';

import { Card, CardHeader } from '@/components/shared/Card';
import { EmptyState } from '@/components/shared/EmptyState';
import { SearchInput } from '@/components/shared/SearchInput';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { PaymentList } from '@/features/payments/PaymentList';
import { STATUS_GROUPS } from '@/features/payments/status';
import { usePaymentSearch } from '@/features/payments/usePaymentSearch';
import type { DateRange } from '@/lib/dateRange';

const PAGE_SIZE = 10;

const ALL = 'all';

export function RecentPayments({ range }: { range: DateRange }) {
  const [text, setText] = useState('');
  const [group, setGroup] = useState<string>(ALL);
  const [page, setPage] = useState(0);
  const search = usePaymentSearch(text);

  // Another period has other pages.
  const period = `${range.from.getTime()}-${range.to.getTime()}`;
  const [shownPeriod, setShownPeriod] = useState(period);
  if (period !== shownPeriod) {
    setShownPeriod(period);
    setPage(0);
  }

  const filtered = text !== '' || group !== ALL;
  return (
    <Card aria-labelledby="recent-title" className="overflow-hidden">
      <CardHeader title="Recent payments" id="recent-title" className="py-4.5">
        <div className="flex gap-3.5 max-sm:w-full">
          <SearchInput
            value={text}
            onChange={(next) => {
              setText(next);
              setPage(0);
            }}
            placeholder="Search payments"
            label="Search payments by name or reference"
            className="min-w-0 flex-1 sm:w-48 sm:flex-none"
          />
          <Select
            value={group}
            onValueChange={(next) => {
              setGroup(next);
              setPage(0);
            }}
          >
            <SelectTrigger aria-label="Payment status">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value={ALL}>All statuses</SelectItem>
              {STATUS_GROUPS.map(({ key, label }) => (
                <SelectItem key={key} value={key}>
                  {label}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </div>
      </CardHeader>
      <PaymentList
        caption="Recent payments"
        search={search}
        filters={{
          status: STATUS_GROUPS.find(({ key }) => key === group)?.statuses,
          from: range.from,
          to: range.to,
          page,
          size: PAGE_SIZE,
        }}
        onPageChange={setPage}
        refresh
        empty={
          filtered ? (
            <EmptyState title="No payments found">Try another name, reference or status.</EmptyState>
          ) : (
            <EmptyState title="No payments in this period">
              Choose a longer period, or create a payment to see it here.
            </EmptyState>
          )
        }
      />
    </Card>
  );
}
