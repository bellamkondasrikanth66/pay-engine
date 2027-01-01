import { StatusBadge } from '@/components/shared/StatusBadge';

import { describeRunStatus } from './status';

export function RunStatusBadge({ status }: { status: string }) {
  const { label, tone } = describeRunStatus(status);
  return <StatusBadge tone={tone}>{label}</StatusBadge>;
}
