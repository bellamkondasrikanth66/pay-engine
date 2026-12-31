import { PlusIcon } from 'lucide-react';

import { Button } from '@/components/ui/button';
import type { Account } from '@/features/accounts/api';

import { useNewPayment } from './newPayment';

export function NewPaymentButton({ source, className }: { source?: Account; className?: string }) {
  const { open } = useNewPayment();
  return (
    <Button className={className} onClick={() => open({ source })}>
      <PlusIcon aria-hidden="true" className="size-3.5 stroke-[2.75]" /> New payment
    </Button>
  );
}
