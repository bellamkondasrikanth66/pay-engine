import { get, post, remove } from '@/api/client';
import { instant } from '@/api/schemas';
import * as z from '@/lib/zod';

const SESSIONS = '/api/v1/demo/sessions';
const CURRENT = `${SESSIONS}/current`;

const answerSchema = z.discriminatedUnion('status', [
  z.object({ status: z.literal('NONE'), developmentAccess: z.boolean() }),
  z.object({
    status: z.enum(['PREPARING', 'READY', 'FAILED']),
    stage: z.string().optional(),
    generation: z.number(),
    csrfToken: z.string(),
    expiresAt: instant,
    endsAt: instant,
    serverTime: instant,
    developmentAccess: z.boolean(),
  }),
]);

export type SessionAnswer = z.infer<typeof answerSchema>;

export const getSession = (signal: AbortSignal) => get(answerSchema, CURRENT, { signal });

/** With the same key again, this finds the workspace of the first request. */
export const launchSession = (key: string) => post(answerSchema, SESSIONS, { idempotencyKey: key });

export const extendSession = () => post(answerSchema, `${CURRENT}/extend`, {});

/** Repeating it does not replace the new workspace, because each request names the one to replace. */
export const resetSession = () => post(answerSchema, `${CURRENT}/reset`, {});

export const endSession = () => remove(CURRENT);
