# Payment recovery

A payment must finish correctly even if a response is lost, a service is down or the
payment service is killed at the worst moment. This document explains how that works.

## Guarantees

1. The ledger posts at most one transfer per payment and one reversal per refund.
2. A payment is `COMPLETED` only with a ledger transaction that matches it.
3. A payment whose outcome is unknown is never called `FAILED`.
4. Unfinished work is always picked up again, until it is resolved or handed to a
   person.

The first guarantee rests on the ledger's
[durable idempotency](../adr/006-durable-idempotency.md). The payment service
contributes the same reference, key and content for every attempt. The database does not
allow it to change them.

## Lost response

```mermaid
sequenceDiagram
    actor C as Client
    participant P as payment-service
    participant DB as payment_db
    participant L as ledger-service

    P->>DB: PROCESSING
    P->>L: Transfer $200, reference R
    L->>L: Commit
    L--xP: Response lost
    P->>DB: PENDING_CONFIRMATION
    P-->>C: 202 Accepted
    Note over P: Recovery worker, after a delay
    P->>DB: Claim a lease
    P->>L: Find posting with reference R
    L-->>P: Transaction
    P->>P: Check that it matches the payment
    P->>DB: COMPLETED
```

## Algorithm

What recovery does depends only on the stored status:

| Status                                     | Known fact                       | Action                      |
| ------------------------------------------ | -------------------------------- | --------------------------- |
| `INITIATED`, `VALIDATING`, `RETRY_SCHEDULED` | Nothing can have been posted   | Check the accounts, have the payment screened unless it was already approved, and send |
| `PROCESSING` with an expired lease         | A request may have been sent     | Ask the ledger              |
| `PENDING_CONFIRMATION`                     | A request may have been posted   | Ask the ledger              |

A payment that may have been sent is never screened again, so this also works while the fraud
service is down.

Asking the ledger means looking up the stored reference:

- **Found and matching:** the work is complete.
- **Found but different** in type, accounts, amount or currency: `MANUAL_REVIEW`.
- **Not found:** the same request is sent again, with the same identifiers.
- **No answer:** try again later.

### "Not found" is not "failed"

The original request may still be on its way or waiting for a lock. Sending it again is
safe either way, because the ledger recognises the reference and the key. If the original
commits first, the second request returns its result.

### A refusal does not settle an earlier request

Suppose the first request is lost and a second one is refused for insufficient funds. The
refusal says nothing about the first request, which could still commit if money arrives.
How much time has passed proves nothing either.

A refusal is therefore final only if every earlier request certainly had no effect, for
example because the connection was refused. If any request was never answered:

- The payment stays `PENDING_CONFIRMATION`, and recovery keeps looking for the posting.
- When the attempts are used up, it goes to `MANUAL_REVIEW`.
- It never becomes `REJECTED` or `FAILED`. The state machine does not allow it, and
  neither do the constraints `ck_payments_no_contradiction` and
  `ck_refunds_no_contradiction`.

The same rules apply to refunds. A payment with an unresolved refund never returns to
`COMPLETED`, because that would allow a second refund.

Nothing is ever reversed because a response was lost.

## Recovery worker

Each instance of the service checks for due work every five seconds. PostgreSQL holds all
coordination, so no message broker or cache is needed.

```mermaid
flowchart TB
    T["Every 5 seconds"] --> C{"Claim the work that has been due longest"}
    C -->|"None left"| T
    C -->|"Leased for 60 seconds"| R["Continue from the stored status"]
    R -->|"Resolved"| D["Store the final status"]
    R -->|"Not resolved"| E{"Attempts left?"}
    E -->|"Yes"| S["Schedule the next attempt"]
    E -->|"No, certainly not posted"| F["FAILED"]
    E -->|"No, not screened"| H["FRAUD_REVIEW"]
    E -->|"No, outcome unknown"| M["MANUAL_REVIEW"]
    D --> C
    S --> C
    F --> C
    M --> C
    H --> C
```

### Several instances

- **Claiming:** one short `UPDATE` selects a due row with `FOR UPDATE SKIP LOCKED` and
  writes a lease. Two instances never claim the same row, and neither waits for the other.
- **Leases:** the lease lasts 60 seconds. The row lock ends with the claim, so no lock is
  held during HTTP calls. If the worker dies, the lease expires and the work is due again.
- **Ownership:** every claim has a new owner ID, and every change checks it in the same
  transaction. A worker that was too slow finds that the lease is no longer its own and
  stops. The `version` column catches changes that overlap exactly.
- **One at a time:** a worker claims an item only when it is ready to process it, so a
  lease never expires in a queue.

A request from a client creates its payment already leased. The worker leaves it alone
unless that request stops making progress.

Leases prevent wasted work. They are not what prevents a double payment: even if two
workers did send the same transfer, the ledger would post it once.

### Retry policy

| Setting           | Default   | Environment variable                 |
| ----------------- | --------- | ------------------------------------ |
| Poll interval     | 5 seconds | `PAYMENT_RECOVERY_POLL_INTERVAL`     |
| Batch size        | 20        | `PAYMENT_RECOVERY_BATCH_SIZE`        |
| Maximum attempts  | 10        | `PAYMENT_RECOVERY_MAX_ATTEMPTS`      |
| First delay       | 2 seconds | `PAYMENT_RECOVERY_INITIAL_DELAY`     |
| Longest delay     | 5 minutes | `PAYMENT_RECOVERY_MAX_DELAY`         |
| Lease             | 60 seconds | `PAYMENT_RECOVERY_LEASE_DURATION`   |
| Enabled           | `true`    | `PAYMENT_RECOVERY_ENABLED`           |

The delay doubles after each attempt. A random part, up to half of the delay, keeps
payments that failed together from returning together. The lease must be longer than the
calls of one attempt, which take at most 23 seconds with the default timeouts.

Every claim counts as an attempt, even if the worker crashes. An item that keeps crashing
its worker therefore cannot be retried forever.

## Crash points

| The process stops                              | Stored status  | What recovery does                       |
| ---------------------------------------------- | -------------- | ---------------------------------------- |
| After storing the payment                      | `INITIATED`    | Starts from the beginning                |
| During account validation                      | `VALIDATING`   | Checks the accounts again                |
| During the fraud screening                     | `VALIDATING`   | Asks again and gets the same assessment  |
| After an approval was stored                   | `VALIDATING`   | Continues with the approval              |
| Before sending the transfer                    | `PROCESSING`   | Finds nothing and sends it               |
| After the ledger committed                     | `PROCESSING`   | Finds the transaction and completes      |
| After receiving success, before storing it     | `PROCESSING`   | Finds the transaction and completes      |

An integration test covers each of these.

## Manual review

A payment ends in `MANUAL_REVIEW` if no attempt could prove the outcome, or if the ledger's
records contradict the payment. Recovery does not touch it again. An operator can
[have the ledger asked again](manual-review.md#unknown-outcomes), and only the expected
transaction settles the payment.

## Known limits

- **No proof of absence:** the ledger cannot cancel a reference or confirm that a request
  will never commit. A payment that lost a request and is then refused every time needs
  manual review, even though it most likely never moved money. A posting that arrives after
  the last attempt does not complete the payment by itself. The
  [reconciliation service](financial-reconciliation.md) finds and reports it, and an operator can
  then complete the payment with it.
- **Account status:** an account can be frozen between the check and the posting. The
  ledger checks again, which shortens the gap but does not close it. See
  [Consistency limits](financial-transaction-flow.md#account-status).
- **Clocks:** leases and retries use each instance's own clock. If clocks differ, work may
  be taken over too early or too late, but the ownership check still prevents conflicting
  updates.
- **Repeated crashes:** a payment whose workers stop before they can record anything
  ends in the status that matches what is known. If it was never screened, it is held in `FRAUD_REVIEW` with
  `FRAUD_SCREENING_UNAVAILABLE`. If it was allowed but never sent, it is `FAILED`. If it may
  have been sent, it needs `MANUAL_REVIEW`.
- **Events** do not take part in recovery. They tell other services about the result,
  including `PAYMENT_PENDING_CONFIRMATION` and `PAYMENT_MANUAL_REVIEW` for open outcomes. See
  [Kafka event contracts](kafka-event-contracts.md#payment-events).
