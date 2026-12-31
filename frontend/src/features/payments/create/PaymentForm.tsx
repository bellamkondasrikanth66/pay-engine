import { zodResolver } from '@hookform/resolvers/zod';
import { Controller, useForm, useWatch } from 'react-hook-form';

import { FormField } from '@/components/shared/FormField';
import { MoneyDisplay } from '@/components/shared/MoneyDisplay';
import { Notice } from '@/components/shared/Notice';
import { DrawerBody, DrawerFooter } from '@/components/shared/ResponsiveDrawer';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { AccountSelect } from '@/features/accounts/AccountSelect';
import { useWallets, type WalletState } from '@/features/accounts/queries';

import { checkAccounts, type PaymentDraft, type PaymentFormInput, paymentFormSchema } from './form';

type PaymentFormProps = {
  initial: PaymentFormInput;
  /** What the payment service did not accept */
  rejection?: { message: string; fields: { field: string; message: string }[] };
  onReview: (draft: PaymentDraft) => void;
  onCancel: () => void;
};

export function PaymentForm({ initial, rejection, onReview, onCancel }: PaymentFormProps) {
  const { control, handleSubmit, register, setError, clearErrors, formState } = useForm<
    PaymentFormInput,
    unknown,
    PaymentDraft
  >({ defaultValues: initial, resolver: zodResolver(paymentFormSchema) });
  const { errors } = formState;
  const [source, destination] = useWatch({ control, name: ['source', 'destination'] });
  const { wallet, isError, refetch } = useWallets(
    [source, destination].filter((account) => account !== null),
  );

  function review(draft: PaymentDraft) {
    const rejections = checkAccounts(draft, wallet);
    for (const { field, message } of rejections) {
      setError(field, { message });
    }
    if (rejections.length === 0) {
      onReview(draft);
    }
  }

  return (
    <form
      noValidate
      className="flex min-h-0 flex-1 flex-col"
      onSubmit={(event) => void handleSubmit(review)(event)}
    >
      <DrawerBody>
        {rejection && (
          <Notice kind="error" title="The payment was not accepted" live>
            <p>{rejection.message} No money was moved.</p>
            {rejection.fields.map(({ field, message }) => (
              <p key={field}>
                {field}: {message}
              </p>
            ))}
          </Notice>
        )}
        <Controller
          control={control}
          name="source"
          render={({ field }) => (
            <FormField
              id="payment-source"
              label="From account"
              error={errors.source?.message}
              hint={source && <AvailableBalance wallet={wallet(source.id)} />}
            >
              {(attributes) => (
                <AccountSelect
                  {...attributes}
                  value={field.value}
                  onChange={(account) => {
                    field.onChange(account);
                    clearErrors('amount'); // It was about the balance of another account.
                  }}
                  onBlur={field.onBlur}
                  excludeId={destination?.id}
                  forPayment
                />
              )}
            </FormField>
          )}
        />
        {isError && (
          <Notice kind="warning" title="The balance is not available right now">
            <p>
              You can continue. The payment is refused if the account does not hold enough money.{' '}
              <Button variant="link" size="link" className="text-sm" onClick={() => void refetch()}>
                Try again
              </Button>
            </p>
          </Notice>
        )}
        <Controller
          control={control}
          name="destination"
          render={({ field }) => (
            <FormField id="payment-destination" label="To account" error={errors.destination?.message}>
              {(attributes) => (
                <AccountSelect
                  {...attributes}
                  value={field.value}
                  onChange={field.onChange}
                  onBlur={field.onBlur}
                  excludeId={source?.id}
                  forPayment
                />
              )}
            </FormField>
          )}
        />
        <FormField id="payment-amount" label="Amount" error={errors.amount?.message}>
          {(attributes) => (
            <div className="relative">
              <span className="pointer-events-none absolute inset-y-0 left-3.5 flex items-center text-muted-foreground">
                $
              </span>
              <Input
                {...attributes}
                {...register('amount')}
                inputMode="decimal"
                autoComplete="off"
                placeholder="0.00"
                className="px-7.5 pr-14 tabular-nums"
              />
              <span className="pointer-events-none absolute inset-y-0 right-3.5 flex items-center text-sm text-muted-foreground">
                USD
              </span>
            </div>
          )}
        </FormField>
        <FormField id="payment-description" label="Description" optional error={errors.description?.message}>
          {(attributes) => <Input {...attributes} {...register('description')} autoComplete="off" />}
        </FormField>
      </DrawerBody>
      <DrawerFooter>
        <Button variant="outline" onClick={onCancel}>
          Cancel
        </Button>
        <Button type="submit">Review payment</Button>
      </DrawerFooter>
    </form>
  );
}

function AvailableBalance({ wallet }: { wallet: WalletState }) {
  switch (wallet.kind) {
    case 'available':
      return (
        <>
          Available balance{' '}
          <MoneyDisplay amount={wallet.balance.balance} className="font-medium text-foreground" />
        </>
      );
    case 'opening':
      return 'The wallet of this account is being opened.';
    case 'missing':
      return 'This account has no wallet yet.';
    case 'unavailable':
      return 'The balance is not available right now.';
    case 'loading':
      return 'Loading the balance';
  }
}
