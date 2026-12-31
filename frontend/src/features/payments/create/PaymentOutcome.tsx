import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router';

import { CorrelationReference } from '@/components/shared/CorrelationReference';
import { Notice } from '@/components/shared/Notice';
import { DrawerBody, DrawerFooter } from '@/components/shared/ResponsiveDrawer';
import { Button } from '@/components/ui/button';
import { formatExactTime } from '@/lib/dates';

import type { Payment } from '../api';
import type { Outcome } from '../outcome';
import { PaymentStatusBadge } from '../PaymentStatusBadge';
import { MAX_POLLS } from '../polling';
import type { PendingPayment } from '../recovery';
import { paymentQuery } from '../queries';
import { RepeatButton } from '../RepeatButton';
import { describePaymentStatus, isInProgress } from '../status';
import { useRefreshOnChange } from '../useRefreshOnChange';
import { PaymentFacts } from './PaymentFacts';

type StoredPaymentProps = { payment: Payment; onClose: () => void; onAnother: () => void };

const HEADLINES: Record<string, { title: string; kind: 'success' | 'warning' | 'error' | 'info' }> = {
  COMPLETED: { title: 'Payment completed', kind: 'success' },
  FRAUD_REVIEW: { title: 'Payment held for review', kind: 'warning' },
  MANUAL_REVIEW: { title: 'Payment needs a manual check', kind: 'warning' },
  PENDING_CONFIRMATION: { title: 'We are confirming this payment', kind: 'warning' },
  REJECTED: { title: 'Payment declined', kind: 'error' },
  FAILED: { title: 'Payment failed', kind: 'error' },
};

/** A payment that the payment service has stored. It is followed until it is finished or held. */
export function StoredPayment({ payment: stored, onClose, onAnother }: StoredPaymentProps) {
  const { data: payment = stored, refetch, dataUpdatedAt } = useQuery(paymentQuery(stored.id));
  useRefreshOnChange(payment.status);
  const { title, kind } = HEADLINES[payment.status] ?? {
    title: 'Payment is being processed',
    kind: 'info' as const,
  };
  const { explanation } = describePaymentStatus(payment.status);
  const moving = isInProgress(payment.status);

  return (
    <>
      <DrawerBody>
        <Notice kind={kind} title={title} live>
          <p>{explanation}</p>
          {moving && <p>You can close this window. The payment continues without it.</p>}
        </Notice>
        <PaymentFacts request={payment} />
        <div className="flex flex-wrap items-center justify-between gap-3 text-sm text-muted-foreground">
          <span>{payment.paymentReference}</span>
          <PaymentStatusBadge status={payment.status} />
        </div>
        {moving && (
          <p className="text-sm text-muted-foreground">
            Last checked at {formatExactTime(new Date(dataUpdatedAt))}. The status is checked {MAX_POLLS}{' '}
            times at most.{' '}
            <Button variant="link" size="link" className="text-sm" onClick={() => void refetch()}>
              Check now
            </Button>
          </p>
        )}
      </DrawerBody>
      <DrawerFooter>
        <Button variant="outline" onClick={onAnother}>
          New payment
        </Button>
        <Button asChild>
          <Link to={`/payments/${payment.id}`} onClick={onClose}>
            View details
          </Link>
        </Button>
      </DrawerFooter>
    </>
  );
}

type RefusedPaymentProps = {
  outcome: Extract<Outcome<Payment>, { kind: 'refused' }>;
  onEdit: () => void;
  onClose: () => void;
};

export function RefusedPayment({ outcome, onEdit, onClose }: RefusedPaymentProps) {
  const { resource, message } = outcome;
  const failed = resource?.status === 'FAILED';
  return (
    <>
      <DrawerBody>
        <Notice kind="error" title={failed ? 'Payment failed' : 'Payment declined'} live>
          <p>{message}</p>
          <p>No money was moved.</p>
        </Notice>
        {resource && (
          <>
            <PaymentFacts request={resource} />
            <p className="text-sm text-muted-foreground">{resource.paymentReference}</p>
          </>
        )}
      </DrawerBody>
      <DrawerFooter>
        {resource && (
          <Button variant="outline" asChild>
            <Link to={`/payments/${resource.id}`} onClick={onClose}>
              View details
            </Link>
          </Button>
        )}
        <Button onClick={onEdit}>Change payment</Button>
      </DrawerFooter>
    </>
  );
}

type UnsentPaymentProps = {
  outcome: Extract<Outcome<Payment>, { kind: 'not-sent' }>;
  pending: PendingPayment;
  submitting: boolean;
  onEdit: () => void;
  onRepeat: () => void;
};

export function UnsentPayment({ outcome, pending, submitting, onEdit, onRepeat }: UnsentPaymentProps) {
  return (
    <>
      <DrawerBody>
        <Notice kind="warning" title="The payment was not sent" live>
          <p>{outcome.message}</p>
          <p>No money was moved. You can send the same payment again.</p>
        </Notice>
        <PaymentFacts request={pending.request} />
        <CorrelationReference id={outcome.correlationId} />
      </DrawerBody>
      <DrawerFooter>
        <Button variant="outline" onClick={onEdit} disabled={submitting}>
          Edit
        </Button>
        <RepeatButton
          label="Try again"
          busyLabel="Sending payment"
          busy={submitting}
          wait={outcome}
          onClick={onRepeat}
        />
      </DrawerFooter>
    </>
  );
}

type UnknownPaymentProps = {
  /** Missing after a reload, when only the request itself is known. */
  outcome: Extract<Outcome<Payment>, { kind: 'unknown' }> | null;
  pending: PendingPayment;
  submitting: boolean;
  onRepeat: () => void;
  onDiscard: () => void;
};

export function UnknownPayment({ outcome, pending, submitting, onRepeat, onDiscard }: UnknownPaymentProps) {
  return (
    <>
      <DrawerBody>
        <Notice kind="warning" title={outcome?.message ?? 'This payment has not been confirmed yet.'} live>
          <p>
            It may have been made, so do not enter it again. “Check payment” finds out what happened. It uses
            the same request, which can never pay twice.
          </p>
        </Notice>
        <PaymentFacts request={pending.request} />
        <div className="space-y-1 text-sm text-muted-foreground">
          <p>Confirmed by you on {formatExactTime(pending.createdAt)}</p>
          <CorrelationReference id={outcome?.correlationId ?? null} />
        </div>
      </DrawerBody>
      <DrawerFooter>
        <Button variant="outline" onClick={onDiscard} disabled={submitting}>
          Stop checking
        </Button>
        <RepeatButton
          label="Check payment"
          busyLabel="Checking payment"
          busy={submitting}
          wait={outcome}
          onClick={onRepeat}
        />
      </DrawerFooter>
    </>
  );
}
