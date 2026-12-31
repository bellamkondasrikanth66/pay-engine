import { useQuery } from '@tanstack/react-query';
import { CheckIcon, ChevronDownIcon } from 'lucide-react';
import { useState } from 'react';

import { describeError } from '@/api/errors';
import { MoneyDisplay } from '@/components/shared/MoneyDisplay';
import { Command, CommandEmpty, CommandInput, CommandItem, CommandList } from '@/components/ui/command';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { useDebounced } from '@/hooks/useDebounced';
import { cn } from '@/lib/utils';

import type { Account } from './api';
import { describeAccount } from './text';
import { accountListQuery, hasNoWallet, useWallets, type WalletState } from './queries';

type AccountSelectProps = {
  id?: string;
  label?: string;
  value: Account | null;
  onChange: (account: Account) => void;
  onBlur?: () => void;
  /** For payments: accounts that cannot take part are shown and cannot be chosen. */
  forPayment?: boolean;
  /** Not offered, because it is already the other side of the payment. */
  excludeId?: string;
  placeholder?: string;
  className?: string;
  'aria-invalid'?: boolean;
  'aria-describedby'?: string;
};

const MAX_OPTIONS = 20;

export function AccountSelect(props: AccountSelectProps) {
  const { value, onChange, onBlur, label, forPayment, excludeId, placeholder, className, ...attributes } =
    props;
  const [open, setOpen] = useState(false);

  return (
    <Popover
      open={open}
      onOpenChange={(next) => {
        setOpen(next);
        if (!next) {
          onBlur?.();
        }
      }}
    >
      <PopoverTrigger
        type="button"
        role="combobox"
        aria-label={label}
        aria-expanded={open}
        className={cn(
          'focus-ring flex min-h-10.5 w-full items-center justify-between gap-3 rounded-lg border border-input bg-card px-3.5 py-1.5 text-left hover:bg-hover aria-invalid:border-destructive',
          className,
        )}
        {...attributes}
      >
        {value ? (
          <span className="min-w-0">
            <span className="block truncate font-medium">{value.customerName}</span>
            <span className="block text-sm text-muted-foreground">{describeAccount(value)}</span>
          </span>
        ) : (
          <span className="text-muted-foreground">{placeholder ?? 'Choose an account'}</span>
        )}
        <ChevronDownIcon className="size-4 shrink-0" aria-hidden="true" />
      </PopoverTrigger>
      <PopoverContent align="start" className="w-(--radix-popover-trigger-width) min-w-72 p-0">
        <Options
          value={value}
          forPayment={forPayment}
          excludeId={excludeId}
          onChoose={(account) => {
            onChange(account);
            setOpen(false);
          }}
        />
      </PopoverContent>
    </Popover>
  );
}

type OptionsProps = {
  value: Account | null;
  forPayment?: boolean;
  excludeId?: string;
  onChoose: (account: Account) => void;
};

function Options({ value, forPayment = false, excludeId, onChoose }: OptionsProps) {
  const [text, setText] = useState('');
  const search = useDebounced(text.trim());
  const { data, error } = useQuery(accountListQuery({ search, page: 0, size: MAX_OPTIONS }));
  const accounts = data?.content.filter((account) => account.id !== excludeId) ?? [];
  const { wallet } = useWallets(data?.content ?? []);

  return (
    <Command shouldFilter={false} label="Accounts">
      <CommandInput placeholder="Search by name or number" value={text} onValueChange={setText} />
      <CommandList>
        <CommandEmpty>
          {error ? describeError(error) : data ? 'No account found.' : 'Loading accounts'}
        </CommandEmpty>
        {accounts.map((account) => {
          const state = wallet(account.id);
          const usable = !forPayment || (account.status === 'ACTIVE' && !hasNoWallet(state));
          return (
            <CommandItem
              key={account.id}
              value={account.id}
              disabled={!usable}
              onSelect={() => onChoose(account)}
              className="gap-3 px-2.5 py-2"
            >
              <CheckIcon
                aria-hidden="true"
                className={cn('size-4 text-brand-text', value?.id !== account.id && 'invisible')}
              />
              <span className="min-w-0 flex-1">
                <span className="block truncate font-medium">{account.customerName}</span>
                <span className="block text-muted-foreground">{describeAccount(account)}</span>
              </span>
              <OptionState account={account} wallet={state} />
            </CommandItem>
          );
        })}
        {data && data.totalElements > MAX_OPTIONS && (
          <p className="border-t px-3 py-2 text-xs text-muted-foreground">
            Showing {MAX_OPTIONS} of {data.totalElements.toLocaleString('en-US')} accounts. Search to find
            others.
          </p>
        )}
      </CommandList>
    </Command>
  );
}

function OptionState({ account, wallet }: { account: Account; wallet: WalletState }) {
  if (account.status !== 'ACTIVE') {
    return <span>Frozen</span>;
  }
  if (wallet.kind === 'available') {
    return <MoneyDisplay amount={wallet.balance.balance} className="font-medium" />;
  }
  if (wallet.kind === 'opening') {
    return <span>Opening wallet</span>;
  }
  return wallet.kind === 'missing' ? <span>No wallet</span> : null;
}
