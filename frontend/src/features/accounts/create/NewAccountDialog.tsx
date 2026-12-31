import { zodResolver } from '@hookform/resolvers/zod';
import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Controller, useForm, useWatch } from 'react-hook-form';
import { Link } from 'react-router';

import { ApiError, describeError } from '@/api/errors';
import { FormField } from '@/components/shared/FormField';
import { Notice } from '@/components/shared/Notice';
import { Button } from '@/components/ui/button';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { readable } from '@/lib/text';
import { cn } from '@/lib/utils';
import * as z from '@/lib/zod';

import { type Account, ACCOUNT_TYPES, createAccount, createCustomer, type Customer } from '../api';
import { accountKeys, useWallets } from '../queries';
import { AccountSelect } from '../AccountSelect';

const text = (max: number, required: string) =>
  z.string().trim().min(1, required).max(max, `Use at most ${max} characters.`);

const schema = z.discriminatedUnion('owner', [
  z.object({
    owner: z.literal('new'),
    firstName: text(100, 'Enter a first name.'),
    lastName: text(100, 'Enter a last name.'),
    email: text(254, 'Enter an email address.').pipe(
      z.email('Enter an email address, such as name@example.com.'),
    ),
    accountType: z.enum(ACCOUNT_TYPES),
  }),
  z.object({
    owner: z.literal('existing'),
    existing: z.custom<Account>((value) => value !== null, 'Choose a customer.'),
    accountType: z.enum(ACCOUNT_TYPES),
  }),
]);

type FormInput = {
  owner: 'new' | 'existing';
  firstName: string;
  lastName: string;
  email: string;
  existing: Account | null;
  accountType: (typeof ACCOUNT_TYPES)[number];
};

const EMPTY: FormInput = {
  owner: 'new',
  firstName: '',
  lastName: '',
  email: '',
  existing: null,
  accountType: 'CHECKING',
};

type NewAccountDialogProps = { open: boolean; onOpenChange: (open: boolean) => void };

export function NewAccountDialog({ open, onOpenChange }: NewAccountDialogProps) {
  const [busy, setBusy] = useState(false);
  return (
    <Dialog open={open} onOpenChange={(next) => !busy && onOpenChange(next)}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>New account</DialogTitle>
          <DialogDescription>
            Use made-up names and addresses. This sandbox is not a place for real customer data.
          </DialogDescription>
        </DialogHeader>
        <NewAccountForm onBusy={setBusy} onClose={() => onOpenChange(false)} />
      </DialogContent>
    </Dialog>
  );
}

function NewAccountForm({ onBusy, onClose }: { onBusy: (busy: boolean) => void; onClose: () => void }) {
  const queryClient = useQueryClient();
  const { control, register, handleSubmit, setError, setValue, formState } = useForm<
    FormInput,
    unknown,
    z.output<typeof schema>
  >({
    defaultValues: EMPTY,
    resolver: zodResolver(schema as unknown as z.ZodType<z.output<typeof schema>, FormInput>),
  });
  const { errors, isSubmitting } = formState;
  const owner = useWatch({ control, name: 'owner' });
  // If only the account could not be created, the next attempt must not create the customer again.
  const [customer, setCustomer] = useState<Customer | null>(null);
  const [created, setCreated] = useState<Account | null>(null);
  const [problem, setProblem] = useState<{ title: string; message: string } | null>(null);

  async function save(input: z.output<typeof schema>) {
    onBusy(true);
    setProblem(null);
    let step = 'customer';
    try {
      let customerId: string;
      if (input.owner === 'existing') {
        customerId = input.existing.customerId;
      } else if (customer) {
        customerId = customer.id;
      } else {
        const { firstName, lastName, email } = input;
        const { data } = await createCustomer({ firstName, lastName, email });
        setCustomer(data);
        customerId = data.id;
      }
      step = 'account';
      const { data } = await createAccount({ customerId, accountType: input.accountType, currency: 'USD' });
      setCreated(data);
    } catch (error) {
      if (error instanceof ApiError && error.code === 'DUPLICATE_EMAIL') {
        setError('email', { message: 'A customer with this email address exists already.' });
      } else {
        setProblem(explain(error, step));
      }
    } finally {
      void queryClient.invalidateQueries({ queryKey: accountKeys.lists });
      onBusy(false);
    }
  }

  if (created) {
    return (
      <>
        <Notice kind="success" title="Account created" live>
          <p>
            {created.customerName} has the account {created.accountNumber}.
          </p>
          <NewWallet account={created} />
        </Notice>
        <DialogFooter>
          <Button variant="outline" onClick={onClose}>
            Close
          </Button>
          <Button asChild>
            <Link to={`/accounts/${created.id}`}>View account</Link>
          </Button>
        </DialogFooter>
      </>
    );
  }

  return (
    <form noValidate className="space-y-5" onSubmit={(event) => void handleSubmit(save)(event)}>
      {problem && (
        <Notice kind="error" title={problem.title} live>
          <p>{problem.message}</p>
        </Notice>
      )}
      {customer ? (
        <Notice kind="info" title={`${customer.firstName} ${customer.lastName} was created`}>
          <p>Only the account is missing.</p>
        </Notice>
      ) : (
        <>
          <Choice
            legend="Customer"
            value={owner}
            options={[
              { value: 'new', label: 'New' },
              { value: 'existing', label: 'Existing' },
            ]}
            onChange={(value) => setValue('owner', value, { shouldValidate: false })}
          />
          {owner === 'new' ? (
            <>
              <div className="grid gap-4 sm:grid-cols-2">
                <FormField id="first-name" label="First name" error={errors.firstName?.message}>
                  {(attributes) => <Input {...attributes} {...register('firstName')} autoComplete="off" />}
                </FormField>
                <FormField id="last-name" label="Last name" error={errors.lastName?.message}>
                  {(attributes) => <Input {...attributes} {...register('lastName')} autoComplete="off" />}
                </FormField>
              </div>
              <FormField id="email" label="Email" error={errors.email?.message}>
                {(attributes) => (
                  <Input {...attributes} {...register('email')} type="email" autoComplete="off" />
                )}
              </FormField>
            </>
          ) : (
            <Controller
              control={control}
              name="existing"
              render={({ field }) => (
                <FormField
                  id="existing-customer"
                  label="Existing customer"
                  error={errors.existing?.message}
                  hint="Choose any account of the customer."
                >
                  {(attributes) => (
                    <AccountSelect
                      {...attributes}
                      value={field.value}
                      onChange={field.onChange}
                      placeholder="Choose a customer"
                    />
                  )}
                </FormField>
              )}
            />
          )}
        </>
      )}
      <Controller
        control={control}
        name="accountType"
        render={({ field }) => (
          <Choice
            legend="Account type"
            value={field.value}
            options={ACCOUNT_TYPES.map((value) => ({ value, label: readable(value) }))}
            onChange={field.onChange}
          />
        )}
      />
      <DialogFooter>
        <Button variant="outline" onClick={onClose} disabled={isSubmitting}>
          Cancel
        </Button>
        <Button type="submit" disabled={isSubmitting} aria-busy={isSubmitting}>
          {isSubmitting ? 'Creating account' : 'Create account'}
        </Button>
      </DialogFooter>
    </form>
  );
}

/** Follows the wallet of the new account, which the services open on their own. */
function NewWallet({ account }: { account: Account }) {
  const { wallet } = useWallets([account]);
  switch (wallet(account.id).kind) {
    case 'available':
      return <p>Its wallet is ready and empty. The account can receive payments.</p>;
    case 'unavailable':
    case 'missing':
      return <p>Its wallet could not be checked. It will be opened automatically.</p>;
    default:
      return <p>Its wallet is being opened.</p>;
  }
}

type ChoiceProps<T extends string> = {
  legend: string;
  value: T;
  options: { value: T; label: string }[];
  onChange: (value: T) => void;
};

function Choice<T extends string>({ legend, value, options, onChange }: ChoiceProps<T>) {
  return (
    <fieldset>
      <legend className="mb-1.5 text-sm font-medium">{legend}</legend>
      <div className="grid grid-cols-2 gap-3">
        {options.map((option) => (
          <label
            key={option.value}
            className={cn(
              'flex h-10.5 cursor-pointer items-center gap-2.5 rounded-lg border px-3.5 has-focus-visible:ring-2 has-focus-visible:ring-ring',
              option.value === value ? 'border-primary bg-brand-tint font-medium' : 'hover:bg-hover',
            )}
          >
            <input
              type="radio"
              name={legend}
              checked={option.value === value}
              onChange={() => onChange(option.value)}
              className="size-4 accent-primary outline-none"
            />
            {option.label}
          </label>
        ))}
      </div>
    </fieldset>
  );
}

/** These requests have no idempotency key, so a missing answer means: look before you repeat it. */
function explain(error: unknown, step: string): { title: string; message: string } {
  if (error instanceof ApiError) {
    const { status, problem } = error;
    const refused = status !== null && status >= 400 && status < 500;
    if (refused || problem.outcome === 'NOT_PERFORMED') {
      const fields = problem.errors?.map(({ message }) => message).join(' ');
      return { title: `The ${step} was not created`, message: fields || describeError(error) };
    }
  }
  return {
    title: `We do not know whether the ${step} was created`,
    message: 'Close this window and search for it in the list before you try again.',
  };
}
