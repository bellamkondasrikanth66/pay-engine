import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef } from 'react';

import { refreshAfterPayment } from './queries';

/** Balances, lists and statistics are outdated as soon as a payment that is followed has moved on. */
export function useRefreshOnChange(status: string | undefined) {
  const queryClient = useQueryClient();
  const known = useRef(status);
  useEffect(() => {
    if (known.current !== undefined && status !== known.current) {
      refreshAfterPayment(queryClient);
    }
    known.current = status;
  }, [queryClient, status]);
}
