# ADR 012: Idempotent event consumption

- **Status:** Accepted
- **Date:** 2026-12-29

## Context

Kafka delivers an event again if the consumer stops before committing its offset, if
partitions move to another instance, or if the producer sent it twice. A customer should not
be told twice that a payment was received. An event that cannot be processed should neither
block the others nor disappear.

## Decision

The notification service records each event ID in its own database, in the transaction that
stores the notifications. The offset is committed after that transaction.

- The primary key of `processed_events` decides whether an event is new. This also works when
  two instances handle it at the same moment.
- A unique constraint on `notifications` is a second barrier.
- The record is kept for a named purpose and not for the Kafka consumer group. A new group
  can therefore read the topic again without repeating notifications.
- Invalid events go to a dead-letter topic at once, and other errors after a few attempts. An
  unavailable database is waited for.
- The listener receives plain bytes and parses them itself. Unreadable messages are then
  handled like any other failure and are preserved exactly.

[Event delivery guarantees](../architecture/event-delivery-guarantees.md) describes the
behaviour in detail.

## Alternatives considered

### Kafka's exactly-once processing

It covers reading from Kafka and writing to Kafka. The result here is a row in PostgreSQL,
which is outside of it.

### Checking first whether the notification exists

Two instances could both check before either of them writes. Events without a notification
would also leave no trace.

### Remembering event IDs in Redis

It could disagree with the notifications after a crash, and it would forget IDs at some point.

### Storing offsets in PostgreSQL

This also avoids repeated processing, but not duplicates that the producer sent.

### Dead-lettering during a database outage

The partition would not have to wait. But all events of the outage would then need a manual
replay, although nothing is wrong with them.

## Consequences

**Benefits**

- Repeated, concurrent and replayed deliveries are harmless.
- Every event that was handled leaves a record, including ignored ones.

**Costs**

- Each event costs an additional insert, and the table grows.
- A partition waits while the database is unavailable or an event is being retried.
- Dead letters need a person who looks at them.
