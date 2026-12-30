# ADR 006: Durable idempotency

- **Status:** Accepted
- **Date:** 2026-12-29

## Context

A caller that receives no response cannot know whether money moved. It must be able to
repeat the request without moving the money twice, even if the service restarted or two
copies arrive at the same moment.

## Decision

Require an `Idempotency-Key` for every posting, and store it in PostgreSQL in the same
transaction as the posting.

- The record holds the key, the operation, a fingerprint of the request, the journal
  transaction and the response.
- The key and the financial effect commit together, so one can never exist without the
  other.
- A repeated request returns the stored response with `Idempotent-Replayed: true`. This
  happens before the accounts are checked, so the answer does not depend on whether an
  account has since been frozen.
- The fingerprint is a SHA-256 hash of the parsed values. The same key with different
  values is rejected.
- A caller also supplies a unique `referenceId`, which identifies the movement itself. It
  stops one movement from being posted under two keys and lets callers look it up.

### Simultaneous duplicates

The posting inserts its key before it touches a balance. A second identical request waits
at the unique constraint. If the first commits, the second returns its result. If the first
rolls back, the second continues.

### Rejected and failed requests

Only successful postings are recorded.

| First attempt                       | Repeating it with the same key                               |
| ----------------------------------- | ------------------------------------------------------------ |
| Posted                              | Returns the original result                                  |
| Rejected, such as too little money  | Is evaluated again and may now succeed                       |
| Failed with `503` or `500`          | Is processed, or returns the result if it had committed      |
| No response                         | Is processed, or returns the result if it had committed      |

A rejection moved no money, so evaluating it again is safe. It means that a caller must
stop using a key once it reports a request to its customer as failed. Otherwise a late
retry could succeed.

## Alternatives considered

### Keys in Redis

Redis is faster, but its write cannot be part of the PostgreSQL transaction. A crash
between the two could lose the key of a completed transfer.

### Recording rejections

Every key would then have one permanent answer. A customer who adds money would need a new
key for the same transfer, and temporary problems would need careful exclusion. The payment
service, which owns the lifecycle of a payment, is a better place to record failure.

### Using only the reference

One identifier would be simpler. Separate values distinguish a retried request from a second
request for the same movement, which usually indicates a bug in the caller.

## Consequences

**Benefits**

- A retry is safe at any time, including after a restart.
- No separate cache or lock service is needed.

**Costs**

- Records are never removed, so the table grows with the journal. Expiring old keys would
  need a retention rule. The unique reference would still prevent a second posting.
- Keys are shared by all callers. Once callers are authenticated, keys should be separate for
  each of them.
