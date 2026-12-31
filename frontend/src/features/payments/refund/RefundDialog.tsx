import { useQueryClient } from '@tanstack/react-query';
import { useCallback, useMemo, useState } from 'react';

import { CorrelationReference } from '@/components/shared/CorrelationReference';
import { FormField } from '@/components/shared/FormField';
import { MoneyDisplay } from '@/components/shared/MoneyDisplay';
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
import { Textarea } from '@/components/ui/textarea';
import { formatMoney } from '@/lib/money';

import { createRefund, type Payment, type Refund, refundSchema } from '../api';
import { paymentKeys, refreshAfterPayment } from '../queries';
import { pendingRefundStore } from '../recovery';
import { RepeatButton } from '../RepeatButton';
import { useSubmission } from '../useSubmission';
import { describeRefundStatus } from './status';

const MAX_REASON = 255;

type RefundDialogProps = {
  payment: Payment;
  recipient: string;
  payer: string;
  open: boolean;
  onOpenChange: (open: boolean) => void;
};

/** Returns the full amount of a payment, after the user has seen what that means. */
export function RefundDialog({ payment, recipient, payer, open, onOpenChange }: RefundDialogProps) {
  const queryClient = useQueryClient();
  const [reason, setReason] = useState('');
  const [error, setError] = useState<string>();
  const store = useMemo(() => pendingRefundStore(payment.id), [payment.id]);
  const send = useCallback(
    (request: { reason: string }, key: string) => createRefund(payment.id, request, key),
    [payment.id],
  );
  const onOutcome = useCallback(() => {
    refreshAfterPayment(queryClient);
    void queryClient.invalidateQueries({ queryKey: paymentKeys.detail(payment.id) });
  }, [payment.id, queryClient]);
  const { pending, outcome, submitting, submit, repeat, discard } = useSubmission<{ reason: string }, Refund>(
    {
      name: 'refund',
      schema: refundSchema,
      store,
      send,
      onOutcome,
    },
  );

  function confirm() {
    const text = reason.trim();
    const problem = checkReason(text);
    setError(problem);
    if (!problem) {
      submit({ reason: text });
    }
  }

  function close() {
    onOpenChange(false);
    if (!pending) {
      discard(); // Only the message about a refund whose outcome is known.
    }
  }

  const uncertain = outcome?.kind === 'unknown' || (pending !== null && outcome === null && !submitting);
  const done = outcome?.kind === 'stored' || (outcome?.kind === 'refused' && outcome.resource !== null);

  return (
    <Dialog open={open} onOpenChange={(next) => !next && !submitting && close()}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>Refund payment</DialogTitle>
          <DialogDescription>
            The full amount goes back from {recipient} to {payer}. A refund cannot be undone.
          </DialogDescription>
        </DialogHeader>
        <p>
          <MoneyDisplay amount={payment.amount} className="text-3xl font-bold tracking-[-0.03em]" />{' '}
          <span className="text-muted-foreground">{payment.currency}</span>
        </p>

        {outcome?.kind === 'stored' && <StoredRefund refund={outcome.resource} />}
        {outcome?.kind === 'refused' && (
          <Notice kind="error" title="The refund was not made" live>
            <p>{outcome.message}</p>
            <p>This request moved no money.</p>
          </Notice>
        )}
        {outcome?.kind === 'invalid' && (
          <Notice kind="error" title="The refund was not accepted" live>
            <p>{outcome.fields.map(({ message }) => message).join(' ') || outcome.message}</p>
          </Notice>
        )}
        {outcome?.kind === 'not-sent' && (
          <Notice kind="warning" title="The refund was not sent" live>
            <p>{outcome.message}</p>
            <p>No money was moved. You can send it again.</p>
            <CorrelationReference id={outcome.correlationId} />
          </Notice>
        )}
        {uncertain && (
          <Notice
            kind="warning"
            title={outcome?.kind === 'unknown' ? outcome.message : 'This refund has not been confirmed yet.'}
            live
          >
            <p>
              The money may have been returned already. “Check refund” finds out what happened. It uses the
              same request, which can never refund twice.
            </p>
            {outcome?.kind === 'unknown' && <CorrelationReference id={outcome.correlationId} />}
          </Notice>
        )}

        {!pending && !done && (
          <FormField
            id="refund-reason"
            label="Reason"
            error={error}
            hint="Stored with the refund and visible in its history."
          >
            {(attributes) => (
              <Textarea
                {...attributes}
                rows={3}
                value={reason}
                onChange={(event) => {
                  setReason(event.target.value);
                  setError(undefined);
                }}
              />
            )}
          </FormField>
        )}

        <DialogFooter>
          <Button variant="outline" onClick={close} disabled={submitting}>
            {done ? 'Close' : 'Cancel'}
          </Button>
          {pending && (uncertain || outcome?.kind === 'not-sent') ? (
            <RepeatButton
              label={uncertain ? 'Check refund' : 'Try again'}
              busyLabel={uncertain ? 'Checking refund' : 'Sending refund'}
              busy={submitting}
              wait={outcome?.kind === 'unknown' || outcome?.kind === 'not-sent' ? outcome : null}
              onClick={repeat}
            />
          ) : (
            !done && (
              <Button onClick={confirm} disabled={submitting} aria-busy={submitting}>
                {submitting ? 'Sending refund' : `Refund ${formatMoney(payment.amount)}`}
              </Button>
            )
          )}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

function StoredRefund({ refund }: { refund: Refund }) {
  const { explanation } = describeRefundStatus(refund.status);
  if (refund.status === 'COMPLETED') {
    return (
      <Notice kind="success" title="Refund completed" live>
        <p>{explanation}</p>
      </Notice>
    );
  }
  return (
    <Notice kind="info" title="The refund is stored" live>
      <p>{explanation} The payment shows its progress.</p>
    </Notice>
  );
}

function checkReason(text: string): string | undefined {
  if (text === '') {
    return 'Enter a reason.';
  }
  if (text.length > MAX_REASON) {
    return `Use at most ${MAX_REASON} characters.`;
  }
  return /\p{Cc}/u.test(text) ? 'Write the reason in one line.' : undefined;
}
