# Transactional outbox

A service that changes its database and then sends a message can fail in between. The change
is then committed, but nobody hears about it. Sending first is no better, because the change
may still be rolled back. PayEngine avoids both: the event is a row in the same database,
written in the same transaction. A separate step publishes it to Kafka.

[ADR 011](../adr/011-transactional-outbox.md) explains the decision and its alternatives.

## Storing an event

- **Payment service:** every published status change of a payment or refund adds its event in
  the transaction of that change.
- **Ledger service:** every posting adds its event in the transaction that writes the entries
  and balances. A deferred trigger refuses a journal transaction without its event.

If storing the event fails, the change is rolled back as well. Kafka is not involved, so its
state cannot affect a payment.

Each service has its own `outbox_events` table in its own database. The code that reads and
writes it is shared in [`libs/transactional-outbox`](../../libs/transactional-outbox). The
module knows nothing about payments or the ledger.

| Column                                  | Purpose                                                     |
| --------------------------------------- | ----------------------------------------------------------- |
| `id`                                    | The event ID that consumers see. It never changes           |
| `aggregate_type`, `aggregate_id`        | What the event is about, for example one payment            |
| `aggregate_sequence`                    | Counts the events of that aggregate, starting at 1          |
| `event_type`, `schema_version`, `payload` | The content. See [the contracts](kafka-event-contracts.md) |
| `topic`, `partition_key`                | Where it is published                                       |
| `correlation_id`, `occurred_at`         | The request that caused it, and when it happened            |
| `status`                                | `PENDING`, `PUBLISHED` or `FAILED`                          |
| `attempt_count`, `next_attempt_at`, `last_error` | Retries                                            |
| `lease_owner`, `lease_expires_at`       | Which publisher is sending it, and until when               |
| `created_at`, `published_at`            | Times for monitoring                                        |

The service's login can update only the columns that describe publication. It cannot change
or delete an event.

## Publishing

```mermaid
stateDiagram-v2
    [*] --> PENDING: committed with the change
    PENDING --> PENDING: claimed, or waiting for a retry
    PENDING --> PUBLISHED: Kafka acknowledged
    PENDING --> FAILED: refused 10 times
    FAILED --> PENDING: reset by an operator
    PUBLISHED --> [*]
```

A publisher runs in every instance of the service and repeats these steps:

1. **Claim** the event that has been due longest, in one short transaction. It uses
   `FOR UPDATE SKIP LOCKED`, so publishers do not wait for each other, and stores a lease
   with a unique owner ID.
2. **Send** it and wait for the acknowledgement. No database lock or transaction is open
   during this time.
3. **Mark** it as `PUBLISHED`, but only if the lease still has the same owner.

An event cannot be claimed while an earlier event of the same aggregate is unpublished.
Events of one payment are therefore sent in order, even by several publishers.

The producer waits for `acks=all` and is idempotent. These settings are fixed in the module
so that no service can weaken them by configuration.

## Recovery

| What happens                                       | Result                                                       |
| -------------------------------------------------- | ------------------------------------------------------------ |
| Kafka is unavailable                               | The event stays `PENDING` and is retried without a limit      |
| Kafka refuses the event, for example as too large  | Up to 10 attempts, then `FAILED`                              |
| The process stops before sending                   | The lease expires and any publisher sends the event           |
| The process stops after Kafka acknowledged         | The lease expires and the event is sent **again** with the same ID |
| A slow publisher finishes after losing its lease   | Its update changes nothing                                    |

The fourth row is why delivery is at least once. No order of steps can avoid it, because
Kafka and PostgreSQL do not share a transaction. Consumers must
[recognise duplicates](event-delivery-guarantees.md#duplicates).

The delay between attempts doubles from 1 to 30 seconds. A random part keeps publishers from
returning at the same moment.

### Failed events

A `FAILED` event blocks the later events of its own aggregate, because publishing them would
break their order. Other aggregates continue. Nothing is dropped. List failed events with:

```bash
docker compose exec postgres sh -c 'PGOPTIONS="-c payengine.workspace=ALL" psql -U "$PAYMENT_DB_USER" -d "$PAYMENT_DB_NAME" -c "SELECT id, event_type, attempt_count, last_error FROM outbox_events WHERE status = '"'FAILED'"'"'
```

After removing the cause, make an event available again, with the same `PGOPTIONS`:

```sql
UPDATE outbox_events SET status = 'PENDING', attempt_count = 0, next_attempt_at = now()
WHERE id = '...' AND status = 'FAILED';
```

## Settings

The ledger service has the same settings with the prefix `LEDGER_OUTBOX_`.

| Environment variable             | Default | Meaning                                                    |
| -------------------------------- | ------- | ---------------------------------------------------------- |
| `PAYMENT_OUTBOX_ENABLED`         | `true`  | Whether this instance publishes. Events are always stored  |
| `PAYMENT_OUTBOX_POLL_INTERVAL`   | `1s`    | Pause between polls                                        |
| `PAYMENT_OUTBOX_BATCH_SIZE`      | `100`   | The most events per poll                                   |
| `PAYMENT_OUTBOX_MAX_ATTEMPTS`    | `10`    | Attempts for an event that Kafka refuses                   |
| `PAYMENT_OUTBOX_INITIAL_DELAY`   | `1s`    | Delay before the first retry                               |
| `PAYMENT_OUTBOX_MAX_DELAY`       | `30s`   | Longest delay                                              |
| `PAYMENT_OUTBOX_LEASE_DURATION`  | `60s`   | Must be longer than one send, which takes at most 15 seconds |

## Metrics

Available from each service at `/actuator/metrics/{name}`:

| Name                          | Meaning                                                  |
| ----------------------------- | -------------------------------------------------------- |
| `payengine.outbox.pending`    | Events waiting to be published                           |
| `payengine.outbox.oldest.age` | Age of the oldest unpublished event                      |
| `payengine.outbox.failed`     | Events that need an operator                             |
| `payengine.outbox.published`  | Events acknowledged by Kafka since the service started   |
| `payengine.outbox.failures`   | Attempts that were not acknowledged                      |
| `payengine.outbox.retries`    | Attempts after the first one                             |

```bash
curl -s http://localhost:8082/actuator/metrics/payengine.outbox.pending
```

A growing age is the best sign of a problem. The number of pending events also rises briefly
during normal load.

### Database session of a killed publisher

PostgreSQL does not notice at once that a client is gone. If a publisher is killed while its
last `UPDATE` waits for a row lock, that statement still runs when the lock becomes free, and
the event is then marked as published by a process that no longer exists.

This needs no intervention. The statement is sent only after Kafka acknowledged the event, so
its content is true, and it changes nothing if another publisher has taken over the lease. The
wait itself ends after the session's `lock_timeout` of 5 seconds. A test kills the connection
in both situations. To see the lease expire in a manual crash test, do not hold a lock on the
event's row: otherwise the abandoned statement completes as soon as the lock is released.

## Known limits

- **Historical records** have no events. Payments and postings from before the outbox existed
  are not published, and there is no replay for them.
- **Published events are kept forever.** A clean-up job would be needed for long-term use.
- **One event at a time** is sent by each instance. This keeps leases short and simple but
  limits throughput.
- **Polling** delays an event by up to one second.
- **A later first attempt** is possible. Only the [Simulation Lab](../adr/034-controlled-failures.md) uses it, and only
  events of the same payment wait.
- **Clocks:** leases use each instance's own clock. If clocks differ, an event may be sent
  twice.
- **Late duplicates:** if a publisher is paused after claiming an event and sends it only
  after another one took over, that duplicate can arrive behind later events. Consumers
  recognise it by its ID.
