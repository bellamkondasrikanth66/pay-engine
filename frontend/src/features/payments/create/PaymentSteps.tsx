import { Step } from '@/components/shared/Step';

import type { Payment, PaymentRequest } from '../api';
import type { Outcome } from '../outcome';
import type { PendingPayment } from '../recovery';
import { type PaymentDraft, type PaymentFormInput, toRequest } from './form';
import { PaymentForm } from './PaymentForm';
import { RefusedPayment, StoredPayment, UnknownPayment, UnsentPayment } from './PaymentOutcome';
import { PaymentReview } from './PaymentReview';

type PaymentStepsProps = {
  input: PaymentFormInput;
  /** What the user is about to confirm. Missing after a reload. */
  draft: PaymentDraft | null;
  pending: PendingPayment | null;
  outcome: Outcome<Payment> | null;
  submitting: boolean;
  submit: (request: PaymentRequest) => void;
  repeat: () => void;
  onReview: (draft: PaymentDraft) => void;
  onEdit: () => void;
  onStartOver: () => void;
  onStopChecking: () => void;
  onClose: () => void;
};

/** Form, review and result. What is certain about the payment decides which one is shown. */
export default function PaymentSteps(props: PaymentStepsProps) {
  const { input, draft, pending, outcome, submitting, submit, repeat } = props;
  const { onReview, onEdit, onStartOver, onStopChecking, onClose } = props;

  if (outcome?.kind === 'stored') {
    return (
      <Step key="stored" label="Result">
        <StoredPayment payment={outcome.resource} onClose={onClose} onAnother={onStartOver} />
      </Step>
    );
  }
  if (outcome?.kind === 'refused') {
    return (
      <Step key="refused" label="Result">
        <RefusedPayment outcome={outcome} onEdit={onEdit} onClose={onClose} />
      </Step>
    );
  }
  if (pending && outcome?.kind === 'not-sent') {
    return (
      <Step key="not-sent" label="Result">
        <UnsentPayment {...{ outcome, pending, submitting }} onEdit={onEdit} onRepeat={repeat} />
      </Step>
    );
  }
  if (pending && (outcome?.kind === 'unknown' || !draft)) {
    return (
      <Step key="unknown" label="Result">
        <UnknownPayment
          {...{ pending, submitting }}
          outcome={outcome?.kind === 'unknown' ? outcome : null}
          onRepeat={repeat}
          onDiscard={onStopChecking}
        />
      </Step>
    );
  }
  if (draft && outcome?.kind !== 'invalid') {
    return (
      <Step key="review" label="Review">
        <PaymentReview
          draft={draft}
          submitting={submitting}
          onEdit={onEdit}
          onConfirm={() => submit(toRequest(draft))}
        />
      </Step>
    );
  }
  return (
    <Step key="form" label="Payment details">
      <PaymentForm
        initial={input}
        rejection={outcome?.kind === 'invalid' ? outcome : undefined}
        onReview={onReview}
        onCancel={onClose}
      />
    </Step>
  );
}
