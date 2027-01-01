import type { Flow } from '../model';
import { fraudulentPayment, highValuePayment } from './fraud';
import { concurrentPayments, duplicatePayment, insufficientBalance } from './payments';
import { delayedNotification, lostResponse, serviceOutage } from './recovery';

const FLOWS: Record<string, Flow> = {
  'duplicate-payment': duplicatePayment,
  'concurrent-payments': concurrentPayments,
  'insufficient-balance': insufficientBalance,
  'high-value-payment': highValuePayment,
  'fraudulent-payment': fraudulentPayment,
  'lost-response': lostResponse,
  'service-outage': serviceOutage,
  'delayed-notification': delayedNotification,
};

/** A scenario that this version of the page does not know has no diagram. */
export const flowOf = (scenario: string): Flow | undefined => FLOWS[scenario];
