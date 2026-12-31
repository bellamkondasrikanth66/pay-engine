# Event delivery guarantees

**Every committed event is delivered at least once, and handling it twice has no second
effect.** PayEngine does not claim exactly-once delivery. Kafka and PostgreSQL do not share a
transaction, so a crash at the wrong moment always leads to a repetition.

| Part                                    | Guarantee                                                            |
| --------------------------------------- | -------------------------------------------------------------------- |
| Payment or posting and its event        | Committed together or not at all                                     |
| Outbox to Kafka                         | At least once, in order for each aggregate                           |
| Kafka to the notification service       | At least once, in order for each partition                           |
| Kafka to the fraud service              | At least once, in order for each partition                           |
| Kafka to the reconciliation service     | At least once, in order for each partition. No order between the two topics |
| Event to its notifications or payment outcome | Stored once, because the database refuses a second time        |

This applies while Kafka keeps its data. An event is lost to a consumer if the only broker's
disk is lost, or if the consumer is down for longer than the retention of 7 days.

## Duplicates

The notification service handles an event in one database transaction:

1. Insert the event ID into `processed_events`. If it is already there, stop.
2. Insert the notifications.
3. Commit.

Only then is the Kafka offset committed.

| The service stops                                  | Result                                                      |
| -------------------------------------------------- | ----------------------------------------------------------- |
| Before the database commit                         | Nothing is stored, and the event is delivered again          |
| After the database commit, before the offset commit | The event is delivered again and recognised                 |

If two instances handle the same event at the same moment, the second insert waits for the
first transaction and then finds the event ID. A second constraint allows each account only
one notification per event, type and channel. The payer and the recipient can still both be
notified about the same event.

## Order

Events about one payment have the same key and are read in the order in which they were
published. Two cases can still change that order:

- An event is replayed from the dead-letter topic after later ones were processed.
- A paused publisher sends a duplicate late. It has no effect.

The notification service checks `aggregateSequence` against the events it already knows:

| Late event                         | Behaviour                                                              |
| ---------------------------------- | ---------------------------------------------------------------------- |
| An outcome, such as `PAYMENT_COMPLETED` | It is still true, so the notification is created with its original time |
| `..._MANUAL_REVIEW`, `PAYMENT_FRAUD_REVIEW`, `PAYMENT_REVIEW_APPROVED` | No notification, because something later is already known              |

Lists are sorted by creation time. Use `sort=occurredAt,desc` for the order in which things
happened. There is no order between different payments.

## When handling fails

| Problem                                             | What happens                                                      |
| --------------------------------------------------- | ----------------------------------------------------------------- |
| Not JSON, a missing or invalid field, or an unsupported `schemaVersion` | Moved to the dead-letter topic at once        |
| Unknown event type in a supported version           | Recorded as processed and otherwise ignored                       |
| Unknown workspace                                   | Moved to the dead-letter topic at once                            |
| Workspace that was removed                          | Skipped and counted                                               |
| Database unavailable                                | Retried without a limit. Later events of the partition wait       |
| Any other error                                     | 5 attempts, then moved to the dead-letter topic                   |
| The dead-letter topic does not accept the event     | The offset is not committed, and the event is tried again          |

The delay between attempts doubles from 1 to 30 seconds. The service waits for the database
because an outage affects every event. Dead-lettering would only move a queue of valid events
to a place where a person must handle each of them.

| Environment variable                   | Default                | Meaning                          |
| -------------------------------------- | ---------------------- | -------------------------------- |
| `NOTIFICATION_CONSUMER_MAX_ATTEMPTS`   | `5`                    | Attempts for unexpected errors   |
| `NOTIFICATION_CONSUMER_INITIAL_DELAY`  | `1s`                   | Delay before the first retry     |
| `NOTIFICATION_CONSUMER_MAX_DELAY`      | `30s`                  | Longest delay, at most 2 minutes |
| `NOTIFICATION_CONSUMER_GROUP`          | `notification-service` | Kafka consumer group             |

## Dead letters

A dead letter has the original key and the original bytes, and these headers:

| Header                                                     | Content                                         |
| ---------------------------------------------------------- | ----------------------------------------------- |
| `original-topic`, `original-partition`, `original-offset`  | Where the event came from                       |
| `event-id`                                                 | The event's ID, if it could be read             |
| `failure-reason`                                           | `MALFORMED_JSON`, `INVALID_EVENT`, `UNSUPPORTED_SCHEMA_VERSION`, `UNKNOWN_WORKSPACE` or `PROCESSING_FAILED` |
| `failed-at`                                                | When it was moved                               |

The headers contain no stack trace or database message. Details are in the service's log.

The original offset is committed only after Kafka has acknowledged the dead letter. If the
service stops between the two, the event is dead-lettered twice.

### Replaying a dead letter

There is deliberately no API for this, because the services have no authentication yet. An
operator with access to the machine uses a script:

1. List the dead letters:

   ```bash
   ./scripts/replay-dead-letter.sh
   ```

2. Find the cause in the service's log and fix it. An event with `MALFORMED_JSON` or
   `INVALID_EVENT` never becomes valid, and its producer has to be fixed instead.
3. Publish the event again, using its offset from the list:

   ```bash
   ./scripts/replay-dead-letter.sh 2
   ```

Replaying is safe even if it is done twice, because the event keeps its ID. The event returns
to the original topic, so every consumer sees it and must recognise duplicates. The dead letter
itself stays until its retention ends.

The commands above are about the notification service. For the fraud service, name it first:

```bash
./scripts/replay-dead-letter.sh fraud
```

## The fraud service

The fraud service reads the same topic to learn how payments ended. It works in the same way,
with these differences:

| Aspect           | Fraud service                                                                    |
| ---------------- | -------------------------------------------------------------------------------- |
| Consumer group   | `fraud-service`, so each of the two services gets every event                    |
| Dead letters     | `payengine.payment.events.v1.fraud.dlt`                                          |
| Effect           | Adds the outcome to the payment's activity. Other events are only recorded       |
| Repeated event   | Recognised by its ID, in the transaction that stores the outcome                 |
| Late outcome     | Counts for the time at which the payment ended. The first outcome stays          |
| Settings         | `FRAUD_CONSUMER_MAX_ATTEMPTS`, `FRAUD_CONSUMER_INITIAL_DELAY`, `FRAUD_CONSUMER_MAX_DELAY` and `FRAUD_CONSUMER_GROUP`, with the same defaults |

## The reconciliation service

The reconciliation service reads the payment and the ledger topic, each with its own consumer
group and dead-letter topic:

| Aspect           | Reconciliation service                                                           |
| ---------------- | -------------------------------------------------------------------------------- |
| Consumer groups  | `reconciliation-service-payments` and `reconciliation-service-ledger`            |
| Dead letters     | `payengine.payment.events.v1.reconciliation.dlt` and `payengine.ledger.events.v1.reconciliation.dlt` |
| Effect           | Updates its copy and plans a verification, in one transaction with the event ID  |
| Late event       | Never replaces a newer state                                                     |
| Lost event       | A [reconciliation run](financial-reconciliation.md#runs) closes the gap, because it does not need events |
| Settings         | `RECONCILIATION_CONSUMER_MAX_ATTEMPTS`, `RECONCILIATION_CONSUMER_INITIAL_DELAY` and `RECONCILIATION_CONSUMER_MAX_DELAY`, with the same defaults |

List its dead letters with:

```bash
./scripts/replay-dead-letter.sh reconciliation
./scripts/replay-dead-letter.sh reconciliation-ledger
```

## Outages

| Unavailable          | Effect                                                                               |
| -------------------- | ------------------------------------------------------------------------------------ |
| Kafka                | Payments continue. Events wait in the outbox, also across restarts of the service     |
| Notification service | Payments continue. Events wait in Kafka for up to 7 days                              |
| Fraud service        | New payments wait, because they [need its decision](fraud-detection-engine.md#when-the-fraud-service-is-unavailable). Events wait in Kafka for up to 7 days |
| Reconciliation service | Nothing waits for it. Events wait in Kafka for up to 7 days, and a run finds everything older |
| `notification_db`    | The consumer waits and continues by itself                                            |
| Payment service      | Its events wait in its database until it runs again                                   |

After an outage, everything catches up without help.

## Notification metrics

Available at `http://localhost:8085/actuator/metrics/{name}`, counted since the start of the
service:

| Name                                            | Tag      | Meaning                                |
| ----------------------------------------------- | -------- | -------------------------------------- |
| `payengine.notifications.events.consumed`       | `type`   | Events handled, without duplicates     |
| `payengine.notifications.events.duplicates`     |          | Repeated events that were recognised   |
| `payengine.notifications.events.dead.lettered`  | `reason` | Events moved to the dead-letter topic  |
| `payengine.notifications.created`               | `type`   | Stored notifications                   |

No metric has a label with an event, account or payment ID.

## Known limits

- `processed_events` grows without a limit. Rows may only be removed once neither Kafka nor
  the dead-letter topic can still contain the event.
- One event that keeps failing delays its partition until it is dead-lettered. With the
  default settings this takes about 15 seconds.
- The dead-letter topic has no alert. Watch the metric or list the topic.
