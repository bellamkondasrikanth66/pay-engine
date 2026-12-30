# Kafka event contracts

Services that exchange events agree only on the message format. They share no Java classes.
The contract is a JSON Schema for each topic, with an example of every event type:

- [Payment events](../../contracts/events/payment-event.v1.schema.json)
- [Ledger events](../../contracts/events/ledger-event.v1.schema.json)
- [Examples](../../contracts/examples)

## Topics

| Topic                                              | Producer             | Consumer             | Partitions | Retention |
| -------------------------------------------------- | -------------------- | -------------------- | ---------- | --------- |
| `payengine.payment.events.v1`                      | payment-service      | notification-service, fraud-service, reconciliation-service | 3 | 7 days    |
| `payengine.ledger.events.v1`                       | ledger-service       | reconciliation-service | 3          | 7 days    |
| `payengine.payment.events.v1.notification.dlt`     | notification-service | An operator          | 1          | 30 days   |
| `payengine.payment.events.v1.fraud.dlt`            | fraud-service        | An operator          | 1          | 30 days   |
| `payengine.payment.events.v1.reconciliation.dlt`   | reconciliation-service | An operator        | 1          | 30 days   |
| `payengine.ledger.events.v1.reconciliation.dlt`    | reconciliation-service | An operator        | 1          | 30 days   |

The replication factor is 1, because there is only one broker locally. A dead-letter topic
names its consumer, since each consumer can fail for its own reasons.

`KAFKA_EVENT_RETENTION_MS` and `KAFKA_DEAD_LETTER_RETENTION_MS` in `.env` change the
retention. To apply new values, run `./scripts/provision-kafka.sh` again.

### Partitioning

The key of a message is its aggregate's ID. Kafka stores messages with the same key in one
partition and keeps their order.

| Topic   | Key                                                                            |
| ------- | ------------------------------------------------------------------------------ |
| Payment | The payment ID, also for refund events                                         |
| Ledger  | The transaction ID. A reversal uses the ID of the transaction it reverses      |

There is no order between different payments. Changing the number of partitions would assign
keys to other partitions and break the order around the change.

## Message format

```json
{
  "eventId": "0f8fad5b-d9cb-469f-a165-708672895002",
  "eventType": "PAYMENT_COMPLETED",
  "schemaVersion": 1,
  "aggregateType": "PAYMENT",
  "aggregateId": "a4163029-84d7-40d9-87d8-2ff1bc58f4e0",
  "aggregateSequence": 2,
  "correlationId": "d65f17fb-76e4-4e76-b98d-d78527f7a64e",
  "occurredAt": "2026-12-30T01:34:12.009860Z",
  "source": "payment-service",
  "payload": {
    "paymentId": "a4163029-84d7-40d9-87d8-2ff1bc58f4e0",
    "paymentReference": "PAY-89SSPQTHPF1A",
    "sourceAccountId": "29c2b9ad-f251-457c-8912-faa5583060cd",
    "destinationAccountId": "63064dd2-07e5-4cdf-99d8-3dfbcc1c5740",
    "amount": "200.00",
    "currency": "USD",
    "ledgerReferenceId": "3f2b8c1e-6a0d-4f57-9c3e-5d1a7b9e2c40",
    "ledgerTransactionId": "8dd29b21-1668-4615-b106-e0e725277a7e"
  }
}
```

- `eventId` stays the same when an event is delivered again. Consumers use it to recognise
  duplicates.
- `aggregateSequence` shows the order of events about the same payment or transaction.
- Amounts are decimal strings, so that no JSON reader can round them.
- `ledgerReferenceId` is the reference that the ledger gets for this payment or refund. It connects
  both services' records even if a payment never learned the transaction's ID. Events from before
  it was introduced do not have it.
- Events contain no names, email addresses or texts written by customers. A payment's
  description and a refund's reason are left out on purpose.

## Payment events

| Type                            | Meaning                                                              |
| ------------------------------- | -------------------------------------------------------------------- |
| `PAYMENT_INITIATED`             | The payment was stored. No money has moved                           |
| `PAYMENT_COMPLETED`             | The ledger confirmed the transfer                                    |
| `PAYMENT_REJECTED`              | A business rule or the fraud screening refused the payment. No money moved |
| `PAYMENT_FAILED`                | A technical problem ended the payment. No money moved                |
| `PAYMENT_PENDING_CONFIRMATION`  | The outcome is unknown. This is **not** a failure                    |
| `PAYMENT_MANUAL_REVIEW`         | The outcome could not be determined automatically                    |
| `PAYMENT_FRAUD_REVIEW`          | The payment is held for review. No money has moved                   |
| `PAYMENT_REVIEW_APPROVED`       | An operator let a held payment continue. No money has moved yet      |
| `PAYMENT_REVIEW_REJECTED`       | An operator declined a held payment. `PAYMENT_REJECTED` follows      |
| `REFUND_INITIATED`              | The refund was stored                                                |
| `REFUND_COMPLETED`              | The ledger confirmed the reversal                                    |
| `REFUND_REJECTED`               | A business rule refused the refund                                   |
| `REFUND_FAILED`                 | A technical problem ended the refund. No money moved                 |
| `REFUND_MANUAL_REVIEW`          | The refund's outcome could not be determined automatically           |

Every operation that was initiated ends with an event, unless its outcome is still open.
Internal steps such as validation are not published. `reasonCode` says why a payment was
rejected, failed or is under review. For a payment that the fraud screening declined, it is
`PAYMENT_DECLINED`, and events never contain a score or the name of a rule. When a refund ends without success, the
payment is still complete, and no second `PAYMENT_COMPLETED` is sent.

## Ledger events

| Type                | Meaning                                          |
| ------------------- | ------------------------------------------------ |
| `DEPOSIT_POSTED`    | Simulated money was deposited                    |
| `TRANSFER_POSTED`   | Money moved between two accounts                 |
| `REVERSAL_POSTED`   | An earlier transaction was reversed in full      |

Each contains the debit and credit entries. It does not contain balances, which only the
ledger service may state.

## Changing a contract

| Change                              | Compatible | What to do                                         |
| ----------------------------------- | ---------- | -------------------------------------------------- |
| Add an optional field               | Yes        | Consumers must ignore fields they do not know      |
| Add an event type                   | Yes        | Consumers must ignore types they do not know       |
| Rename or remove a field            | No         | New `schemaVersion` and a new topic, such as `.v2` |
| Change a field's type or meaning    | No         | The same                                           |

`PAYMENT_FRAUD_REVIEW`, the two review decisions and `ledgerReferenceId` were added in this way.
Services that did not know them yet would have ignored them.

Tests check these promises on both sides:

- The payment and ledger services compare every type of event they really produce with the
  schema, and its fields with those of the published example.
- The notification, fraud and reconciliation services read the published examples, and their tests
  build their events from them.

A change that breaks the other side therefore fails the build.
