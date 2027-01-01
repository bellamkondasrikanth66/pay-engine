import type { Flow } from '../model';
import { concurrentPayments, duplicatePayment, insufficientBalance } from './payments';

const FLOWS: Record<string, Flow> = {
  'duplicate-payment': duplicatePayment,
  'concurrent-payments': concurrentPayments,
  'insufficient-balance': insufficientBalance,
};

/** A scenario that this version of the page does not know has no diagram. */
export const flowOf = (scenario: string): Flow | undefined => FLOWS[scenario];
