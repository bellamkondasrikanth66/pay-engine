import * as z from '@/lib/zod';

/**
 * What is needed to ask about a request that never got an answer: its key and its exact content.
 * It is written before the request is sent and deleted as soon as the outcome is known, and the
 * browser deletes it when the tab is closed.
 */
const submissionSchema = z.object({
  key: z.uuid(),
  createdAt: z.iso.datetime(),
  request: z.object({
    sourceAccountId: z.uuid(),
    destinationAccountId: z.uuid(),
    amount: z.string(),
    currency: z.literal('USD'),
    description: z.string().optional(),
  }),
});

export type PendingPayment = z.infer<typeof submissionSchema>;

const refundSubmissionSchema = z.object({
  key: z.uuid(),
  createdAt: z.iso.datetime(),
  request: z.object({ reason: z.string() }),
});

export type PendingRefund = z.infer<typeof refundSubmissionSchema>;

type Store<T> = { read: () => T | null; write: (value: T) => boolean; clear: () => void };

function sessionStore<T>(name: string, schema: z.ZodType<T>): Store<T> {
  return {
    read() {
      try {
        const text = sessionStorage.getItem(name);
        return text === null ? null : schema.parse(JSON.parse(text));
      } catch {
        return null;
      }
    },
    write(value) {
      try {
        sessionStorage.setItem(name, JSON.stringify(value));
        return true;
      } catch {
        return false; // Recovery then works until the page is left.
      }
    },
    clear() {
      try {
        sessionStorage.removeItem(name);
      } catch {
        // There was nothing to delete.
      }
    },
  };
}

export const pendingPaymentStore = sessionStore('payengine.pending-payment', submissionSchema);

export const pendingRefundStore = (paymentId: string) =>
  sessionStore(`payengine.pending-refund.${paymentId}`, refundSubmissionSchema);
