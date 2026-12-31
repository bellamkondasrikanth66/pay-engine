import { DrawerBody, DrawerFooter } from '@/components/shared/ResponsiveDrawer';
import { Button } from '@/components/ui/button';
import { formatMoney } from '@/lib/money';

import { type PaymentDraft, toRequest } from './form';
import { PaymentFacts } from './PaymentFacts';

type PaymentReviewProps = {
  draft: PaymentDraft;
  submitting: boolean;
  onEdit: () => void;
  onConfirm: () => void;
};

export function PaymentReview({ draft, submitting, onEdit, onConfirm }: PaymentReviewProps) {
  return (
    <>
      <DrawerBody>
        <PaymentFacts request={toRequest(draft)} accounts={[draft.source, draft.destination]} />
        <p className="text-sm text-muted-foreground">
          Check the details before you confirm. A payment cannot be changed afterwards. This is a sandbox, so
          only virtual money moves.
        </p>
      </DrawerBody>
      <DrawerFooter>
        <Button variant="outline" onClick={onEdit} disabled={submitting}>
          Edit
        </Button>
        <Button onClick={onConfirm} disabled={submitting} aria-busy={submitting}>
          {submitting ? 'Sending payment' : `Pay ${formatMoney(draft.amount)}`}
        </Button>
      </DrawerFooter>
    </>
  );
}
