import { StatusBadge } from '@/components/shared/StatusBadge';

import { describePaymentStatus } from './status';

export function PaymentStatusBadge({ status }: { status: string }) {
  const { label, tone } = describePaymentStatus(status);
  return <StatusBadge tone={tone}>{label}</StatusBadge>;
}
