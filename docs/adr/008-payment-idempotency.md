# ADR 008: Payment idempotency

- **Status:** Accepted
- **Date:** 2026-12-29

## Context

Clients repeat requests when they lose a response, and users click twice. The ledger
already recognises repeated postings, but only if it receives the same identifiers. Two
payments created from one customer request would have different ones, and both would be
paid.

## Decision

Use two separate layers.

| Layer                  | Key chosen by   | Protects against                              |
| ---------------------- | --------------- | --------------------------------------------- |
| Client to payment      | The client      | Creating two payments for one request         |
| Payment to ledger      | Payment service | Posting twice for one payment                 |

**Client layer**

- `Idempotency-Key` is required for payments and refunds.
- The key, a fingerprint of the request and the new payment are stored in one transaction,
  before any other service is called. A unique constraint decides between simultaneous
  requests.
- A repeated request returns the resource in its **current** state and never runs the
  workflow again. The same key with a different request is a conflict.
- Rejected and failed payments keep their key. The answer to a request does not change
  once it is final.

**Ledger layer**

- Each payment and refund gets its own random reference and ledger key when it is stored.
- Every attempt uses them, and the service's database login has no right to change them.
- They are never shown to clients, and the client's key is never sent to the ledger.

## Replay responses

| State of the first request | Response to a repeated one                             |
| -------------------------- | ------------------------------------------------------ |
| Completed                  | `200` instead of `201`                                 |
| In progress or in review   | `202` with the current state                           |
| Rejected or failed         | The same error, including the stored resource          |

`Idempotent-Replayed: true` marks all of them. The ledger instead returns the original
response unchanged. The difference is deliberate: a posting is final when it is created,
while a payment continues to change.

## Alternatives considered

### Storing the first response

A repeated request would get an outdated answer, such as `202` for a payment that has
since completed.

### Passing the client's key to the ledger

One key would be simpler. But clients could then collide with keys of other callers of
the ledger, and a payment and its refund need different keys anyway.

### Allowing a rejected payment's key to be used again

The ledger allows this. For a customer-facing API, one key should have one final answer.
Otherwise a delayed retry could pay after the customer was told that the payment failed.

## Consequences

**Benefits**

- A client can safely repeat a request at any time.
- A database trigger refuses a payment or refund without a stored key, so an error in the
  code cannot silently bypass this protection.

**Costs**

- Keys do not expire, so the table grows with the number of payments.
- Keys are shared by all clients. Once clients are authenticated, keys should be separate
  for each of them.
