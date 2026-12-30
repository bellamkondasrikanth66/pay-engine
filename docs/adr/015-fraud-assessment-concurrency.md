# ADR 015: Fraud assessment concurrency

- **Status:** Accepted
- **Date:** 2026-12-30

## Context

A limit such as "at most five attempts per minute" has to hold when twenty payments of one
account arrive at the same moment, also at several instances of the service. Each assessment
reads the earlier attempts and then adds its own. If two do this at the same time, neither sees
the other.

## Decision

Assessments of the same paying account take turns with a row lock in PostgreSQL.

1. Insert the account into `account_locks` if it is missing, and lock its row.
2. Look again whether the payment was assessed in the meantime.
3. Read the time, the rules and the activity.
4. Store the assessment, its results, the alert and the attempt, and commit.

The unique payment ID is a second barrier. It also covers two requests for one payment that name
different payers and therefore take different locks.

Waiting ends after two seconds with `503 FRAUD_SERVICE_BUSY`. The payment service waits up to
five seconds, so it normally receives this answer instead of a timeout.

## Alternatives considered

### A lock in Java

It works only within one instance.

### Serializable transactions

PostgreSQL would notice the conflict and cancel transactions, which then have to be repeated.
With many payments of one account, most of the work would be repeated.

### Advisory locks

They need no table. But they use numbers, so a UUID has to be shortened, and two accounts could
share a lock. They are also harder to see and to explain.

### Counters in Redis

They are fast. But they could disagree with the stored assessments after a crash, and a sliding
window needs more than one counter. Redis is not part of the system yet.

### Counting attempts from Kafka events

Events arrive after the payment. A quick series of payments would be over before the first event.

## Consequences

**Benefits**

- Limits are exact, for any number of instances and without Kafka.
- Different accounts do not wait for each other.

**Costs**

- Payments of one account are assessed one after the other. This limits how many payments a
  single very active account can make.
- `account_locks` gets a row for every account that ever paid.
