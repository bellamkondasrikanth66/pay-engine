import { createContext, useContext } from 'react';

import type { Account } from '@/features/accounts/api';

export type NewPayment = {
  /** Shows the form, or the payment that still has no known outcome. */
  open: (options?: { source?: Account }) => void;
};

export const NewPaymentContext = createContext<NewPayment | null>(null);

export function useNewPayment(): NewPayment {
  const value = useContext(NewPaymentContext);
  if (!value) {
    throw new Error('useNewPayment needs a NewPaymentProvider');
  }
  return value;
}
