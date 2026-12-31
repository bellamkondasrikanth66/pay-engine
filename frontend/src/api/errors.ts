import { parseExactJson } from '@/lib/json';
import * as z from '@/lib/zod';

/** The format of all errors (RFC 9457). Only the status is certain to be there. */
const problemSchema = z.object({
  title: z.string().optional(),
  detail: z.string().optional(),
  code: z.string().optional(),
  outcome: z.enum(['NOT_PERFORMED', 'UNKNOWN']).optional(),
  correlationId: z.string().optional(),
  errors: z.array(z.object({ field: z.string(), message: z.string() })).optional(),
  payment: z.unknown().optional(),
  refund: z.unknown().optional(),
});

type Problem = z.infer<typeof problemSchema>;

export type ErrorKind =
  /** The gateway or a service answered with an error. */
  | 'problem'
  /** There was no answer. */
  | 'network'
  | 'timeout'
  /** The answer was not what the contract promises. */
  | 'invalid-response';

export class ApiError extends Error {
  override readonly name = 'ApiError';
  readonly kind: ErrorKind;
  readonly status: number | null;
  readonly problem: Problem;
  readonly correlationId: string | null;
  /** How long to wait before the next request, in seconds. */
  readonly retryAfter: number | null;

  constructor(
    kind: ErrorKind,
    message: string,
    details: {
      status?: number;
      problem?: Problem;
      correlationId?: string | null;
      retryAfter?: number | null;
    } = {},
  ) {
    super(message);
    this.kind = kind;
    this.status = details.status ?? null;
    this.problem = details.problem ?? {};
    this.correlationId = details.problem?.correlationId ?? details.correlationId ?? null;
    this.retryAfter = details.retryAfter ?? null;
  }

  get code(): string | null {
    return this.problem.code ?? null;
  }

  get isNotFound(): boolean {
    return this.status === 404;
  }

  get isRateLimited(): boolean {
    return this.status === 429;
  }

  /** A later attempt can succeed without anything being changed. */
  get isTemporary(): boolean {
    return (
      this.kind !== 'invalid-response' && (this.status === null || [429, 502, 503, 504].includes(this.status))
    );
  }
}

export function toApiError(response: Response, body: string, sentCorrelationId: string | null): ApiError {
  const status = response.status;
  const problem = readProblem(body);
  return new ApiError('problem', problem.detail ?? defaultMessage(status), {
    status,
    problem,
    correlationId: response.headers.get('X-Correlation-Id') ?? sentCorrelationId,
    retryAfter: readSeconds(response.headers.get('Retry-After')),
  });
}

function readProblem(body: string): Problem {
  try {
    return problemSchema.catch({}).parse(parseExactJson(body));
  } catch {
    // A proxy or a crash can answer with something that is not JSON.
    return {};
  }
}

export function readSeconds(header: string | null): number | null {
  return header !== null && /^\d+$/.test(header) ? Number(header) : null;
}

function defaultMessage(status: number): string {
  if (status === 429) {
    return 'Too many requests. Wait a moment and try again.';
  }
  return status >= 500 ? 'The service could not answer the request.' : 'The request was not accepted.';
}

/** Text for the user. Only errors of the API have a message that is meant for them. */
export function describeError(error: unknown): string {
  return error instanceof ApiError ? error.message : 'Something unexpected happened.';
}
