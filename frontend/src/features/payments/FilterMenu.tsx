import { CheckIcon, ListFilterIcon } from 'lucide-react';
import { useId, useState } from 'react';

import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import type { Account } from '@/features/accounts/api';
import { AccountSelect } from '@/features/accounts/AccountSelect';
import { parseAmountInput, toCents } from '@/lib/money';
import { cn } from '@/lib/utils';

import { countFilters, type PaymentListFilters } from './filters';
import { describePaymentStatus, PAYMENT_STATUSES } from './status';

type FilterMenuProps = {
  filters: PaymentListFilters;
  /** The account that belongs to the ID in the filters, as soon as it is known */
  account: Account | null;
  onChange: (changes: Partial<PaymentListFilters>) => void;
};

export function FilterMenu({ filters, account, onChange }: FilterMenuProps) {
  const [open, setOpen] = useState(false);
  const active = countFilters({ ...filters, search: '' });

  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger asChild>
        <Button variant="outline">
          <ListFilterIcon aria-hidden="true" /> Filters{active > 0 && ` (${active})`}
        </Button>
      </PopoverTrigger>
      <PopoverContent
        align="start"
        className="max-h-(--radix-popover-content-available-height) w-[min(26rem,calc(100vw-1.5rem))] overflow-y-auto p-0"
      >
        <FilterForm
          filters={filters}
          account={account}
          onApply={(changes) => {
            onChange(changes);
            setOpen(false);
          }}
        />
      </PopoverContent>
    </Popover>
  );
}

type FilterFormProps = {
  filters: PaymentListFilters;
  account: Account | null;
  onApply: (changes: Partial<PaymentListFilters>) => void;
};

function FilterForm({ filters, account: initialAccount, onApply }: FilterFormProps) {
  const id = useId();
  const [statuses, setStatuses] = useState(filters.statuses);
  const [account, setAccount] = useState(initialAccount);
  const [values, setValues] = useState({
    from: filters.from,
    to: filters.to,
    min: filters.min,
    max: filters.max,
  });
  const [error, setError] = useState<string>();

  const toggle = (status: string) =>
    setStatuses((chosen) =>
      chosen.includes(status) ? chosen.filter((other) => other !== status) : [...chosen, status],
    );

  function apply() {
    const min = readAmount(values.min);
    const max = readAmount(values.max);
    if (min === null || max === null) {
      setError('Enter amounts in dollars, such as 1,250.00.');
    } else if (min && max && toCents(min) > toCents(max)) {
      setError('The smallest amount must not be above the largest one.');
    } else if (values.from && values.to && values.from > values.to) {
      setError('The last day must not be before the first one.');
    } else {
      onApply({ ...values, min, max, statuses, account: account?.id ?? '' });
    }
  }

  const input = (name: keyof typeof values, label: string, type: 'date' | 'text') => (
    <div className="space-y-1.5">
      <Label htmlFor={`${id}-${name}`}>{label}</Label>
      <Input
        id={`${id}-${name}`}
        type={type}
        inputMode={type === 'text' ? 'decimal' : undefined}
        placeholder={type === 'text' ? '0.00' : undefined}
        autoComplete="off"
        value={values[name]}
        onChange={(event) => setValues({ ...values, [name]: event.target.value })}
        className={cn(type === 'date' && 'px-2.5')}
      />
    </div>
  );

  return (
    <form
      noValidate
      aria-label="Filters"
      onSubmit={(event) => {
        event.preventDefault();
        apply();
      }}
    >
      <div className="space-y-5 p-4">
        <fieldset>
          <legend className="mb-2 font-medium">Status</legend>
          <div className="flex flex-wrap gap-1.5">
            {PAYMENT_STATUSES.map((status) => {
              const chosen = statuses.includes(status);
              return (
                <button
                  key={status}
                  type="button"
                  aria-pressed={chosen}
                  onClick={() => toggle(status)}
                  className={cn(
                    'focus-ring inline-flex h-8 items-center gap-1.5 rounded-md border px-2.5 text-sm transition-colors',
                    chosen
                      ? 'border-primary bg-brand-tint font-medium text-brand-text'
                      : 'text-muted-foreground hover:bg-muted hover:text-foreground',
                  )}
                >
                  {chosen && <CheckIcon className="size-3.5" aria-hidden="true" />}
                  {describePaymentStatus(status).label}
                </button>
              );
            })}
          </div>
        </fieldset>
        <div className="space-y-1.5">
          <div className="flex items-center justify-between">
            <Label htmlFor={`${id}-account`}>Account</Label>
            {account && (
              <Button variant="link" size="link" className="text-sm" onClick={() => setAccount(null)}>
                Remove account
              </Button>
            )}
          </div>
          <AccountSelect
            id={`${id}-account`}
            value={account}
            onChange={setAccount}
            placeholder="Payer or recipient"
          />
        </div>
        <div className="grid grid-cols-2 gap-3">
          {input('from', 'First day', 'date')}
          {input('to', 'Last day', 'date')}
          {input('min', 'Smallest amount', 'text')}
          {input('max', 'Largest amount', 'text')}
        </div>
        {error && (
          <p role="alert" className="text-sm text-destructive-text">
            {error}
          </p>
        )}
      </div>
      <div className="sticky bottom-0 border-t bg-popover p-4">
        <Button type="submit" className="w-full">
          Apply filters
        </Button>
      </div>
    </form>
  );
}

/** Empty text means no limit, and null means that the text is not an amount. */
function readAmount(text: string): string | null {
  return text.trim() === '' ? '' : (parseAmountInput(text).amount ?? null);
}
