import { useQueryClient } from '@tanstack/react-query';
import { lazy, type ReactNode, Suspense, useCallback, useMemo, useState } from 'react';

import { ConfirmationDialog } from '@/components/shared/ConfirmationDialog';
import { LoadingRows } from '@/components/shared/LoadingSkeleton';
import { Notice } from '@/components/shared/Notice';
import { ResponsiveDrawer } from '@/components/shared/ResponsiveDrawer';
import { Button } from '@/components/ui/button';
import type { Account } from '@/features/accounts/api';
import { formatMoney } from '@/lib/money';

import { createPayment, type Payment, paymentSchema } from '../api';
import type { Outcome } from '../outcome';
import { refreshAfterPayment } from '../queries';
import { pendingPaymentStore } from '../recovery';
import { useSubmission } from '../useSubmission';
import { EMPTY_FORM, type PaymentDraft, type PaymentFormInput } from './form';
import { NewPaymentContext } from './newPayment';

/** The form is only needed when somebody pays. */
const PaymentSteps = lazy(() => import('./PaymentSteps'));

/**
 * Holds the payment that is being made above all pages. Leaving the page or closing the drawer
 * therefore never loses a payment with an unknown outcome.
 */
export function NewPaymentProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient();
  const [isOpen, setIsOpen] = useState(false);
  const [input, setInput] = useState<PaymentFormInput>(EMPTY_FORM);
  const [draft, setDraft] = useState<PaymentDraft | null>(null);
  const [asking, setAsking] = useState(false);

  const onOutcome = useCallback(
    (result: Outcome<Payment>) => {
      const known = result.kind === 'stored' || result.kind === 'refused' ? result.resource : null;
      refreshAfterPayment(queryClient, known ?? undefined);
    },
    [queryClient],
  );
  const { pending, outcome, submitting, submit, repeat, discard } = useSubmission({
    name: 'payment',
    schema: paymentSchema,
    store: pendingPaymentStore,
    send: createPayment,
    onOutcome,
  });

  const startOver = useCallback(
    (source: Account | null = null) => {
      discard();
      setDraft(null);
      setInput({ ...EMPTY_FORM, source });
    },
    [discard],
  );

  /** Back to the form with everything that was entered. The next confirmation creates a new key. */
  function edit() {
    discard();
    setDraft(null);
  }

  const open = useCallback(
    ({ source }: { source?: Account } = {}) => {
      if (!pending) {
        startOver(source);
      }
      setIsOpen(true);
    },
    [pending, startOver],
  );

  const context = useMemo(() => ({ open }), [open]);

  return (
    <NewPaymentContext value={context}>
      {children}
      {pending && !isOpen && (
        <Notice
          kind="warning"
          className="fixed inset-x-4 bottom-4 z-40 mx-auto max-w-xl border border-warning/40 shadow-overlay"
        >
          <p>
            A payment of {formatMoney(pending.request.amount)} has not been confirmed yet.{' '}
            <Button variant="link" size="link" className="text-sm" onClick={() => setIsOpen(true)}>
              Show payment
            </Button>
          </p>
        </Notice>
      )}
      <ResponsiveDrawer
        open={isOpen}
        // An answer is on its way, and it must not arrive unseen.
        onOpenChange={(next) => !submitting && setIsOpen(next)}
        title="New payment"
        description="Transfer virtual money between two accounts."
      >
        <Suspense fallback={<LoadingRows rows={4} />}>
          <PaymentSteps
            {...{ input, draft, pending, outcome, submitting, submit, repeat }}
            onReview={(next) => {
              discard();
              setInput(next);
              setDraft(next);
            }}
            onEdit={edit}
            onStartOver={() => startOver()}
            onStopChecking={() => setAsking(true)}
            onClose={() => setIsOpen(false)}
          />
        </Suspense>
      </ResponsiveDrawer>
      <ConfirmationDialog
        open={asking}
        onOpenChange={setAsking}
        title="Stop checking this payment?"
        confirmLabel="Stop checking"
        cancelLabel="Keep checking"
        onConfirm={() => {
          startOver();
          setIsOpen(false);
        }}
      >
        <p>
          This does not cancel the payment. It may have been made already. Look for it on the payments page
          before you enter it again.
        </p>
      </ConfirmationDialog>
    </NewPaymentContext>
  );
}
