# ADR 010: Kafka event streaming

- **Status:** Accepted
- **Date:** 2026-12-29

## Context

Notifications should follow a payment without slowing it down or being able to stop it.
Reconciliation will need the same information later. If the payment service called each of
them, it would have to know all of them and handle each one's failures.

## Decision

The payment and ledger services publish facts to Apache Kafka, and other services subscribe.

- Money still moves through synchronous calls. The payment service remains the
  [orchestrator](007-payment-orchestration.md), and its recovery does not use Kafka.
- Each producer has one versioned topic. The key is the payment or the ledger transaction,
  which keeps the events about it in order.
- Messages are JSON. Their contract is a JSON Schema in the repository, and tests on both
  sides check it.
- Topics are created by a script. The broker does not create topics by itself, so a mistyped
  name is an error and not a new topic.
- Local development uses a single broker in KRaft mode.

## Alternatives considered

### Calling the notification service directly

This needs no new infrastructure. But a payment would have to wait for notifications or give
up on them, and every new consumer would change the payment service.

### RabbitMQ

It would be sufficient for notifications. Kafka keeps events after they are read, so a new
consumer such as reconciliation can start from older events, and it keeps the order of each
key without extra work.

### PostgreSQL as the queue

The outbox table already is one. But other services would need access to it, which breaks
[database ownership](003-service-database-ownership.md).

### One topic for each event type

Consumers could subscribe more selectively, but there would be no order between
`PAYMENT_COMPLETED` and `REFUND_COMPLETED` of the same payment.

### Avro with a schema registry

It gives smaller messages and checks compatibility centrally. It would also be another
service to run, for two topics in one repository.

## Consequences

**Benefits**

- Consumers can fail, stop or be added without changing or blocking payments.
- A stopped consumer continues where it left off.

**Costs**

- Kafka is another system to run and needs several hundred megabytes of memory.
- Notifications appear shortly after a payment and not together with it.
- Delivery is at least once, so every consumer must
  [recognise duplicates](012-idempotent-event-consumption.md).
- A single broker has no replicas. Its data is not protected against the loss of its disk.
