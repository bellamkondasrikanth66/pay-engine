# Financial reconciliation

The reconciliation service checks, independently of both, that the payment service and the
ledger agree. It answers one question again and again: does every payment have exactly the
ledger transactions that its status promises, and does every ledger transaction have a
reason?

It reports what it finds and never repairs anything. It has no write access to a payment, a
balance or a journal entry, and no database login except its own.

## Principles

1. **The ledger is the source of truth for money, and the payment service for what a customer
   asked for.** The copies in `reconciliation_db` belong to neither.
2. **A missing answer is not a missing record.** If a service does not answer, or its answer
   is incomplete, nothing is concluded.
3. **A difference needs proof from both services, twice, and time to disappear.** Local copies
   may show that everything fits, but never that something is wrong.
4. **Only identifiers connect two records.** Equal amounts at nearly the same time prove nothing.
5. **A run that did not look at everything never looks clean.** The database refuses to store
   such a result.

## Overview

```mermaid
flowchart LR
    PAY["payment-service"] -.->|"payment events"| EVT
    LED["ledger-service"] -.->|"ledger events"| EVT
    subgraph REC["reconciliation-service"]
        EVT["Event consumers"] --> DB[("reconciliation_db")]
        DB --> Q["Verification worker"]
        RUN["Run worker"] --> VER
        Q --> VER["Verifier and rules"]
        VER --> DB
        DB --> API["REST API"]
    end
    VER -->|"read only (HTTP)"| PAY
    VER -->|"read only (HTTP)"| LED
    RUN -->|"scan pages (HTTP)"| PAY
    RUN -->|"scan pages (HTTP)"| LED
    API --> OP["Operator"]
```

Two paths lead to the same verifier:

| Path   | Trigger                         | Strength                                      | Weakness                             |
| ------ | ------------------------------- | --------------------------------------------- | ------------------------------------ |
| Events | A payment or posting was announced | Notices a problem within minutes           | Cannot see what was never announced  |
| Runs   | Schedule or operator            | Sees every record, also from before Kafka     | Reads more, and only from time to time |

## From an event to a result

```mermaid
sequenceDiagram
    participant K as Kafka
    participant R as reconciliation-service
    participant DB as reconciliation_db
    participant P as payment-service
    participant L as ledger-service

    K->>R: PAYMENT_COMPLETED
    R->>DB: Event ID, copy and queue entry in one transaction
    K->>R: TRANSFER_POSTED, before or after it
    R->>DB: The same
    Note over R: After the grace period
    R->>DB: Compare the copies
    alt Both services reported the same
        R->>DB: MATCHED
    else Something is missing or different
        R->>P: Read the payment
        R->>L: Read its transactions
        R->>R: Compare
        opt Still different
            R->>P: Read again
            R->>L: Read again
        end
        R->>DB: Result, and a finding if both looks agree
    end
```

The two topics have no common order, so an event can arrive long before its counterpart. That
is why nothing is judged before the grace period of two minutes. If it is over and the
counterpart is still missing, the services are asked. Usually they simply agree, and
only one topic was behind.

A deposit, a rejected payment or a held payment has no counterpart. An event about it is
therefore always confirmed with the services. An event alone does not prove that the ledger
really has the deposit.

If a service does not answer, the queue entry stays and is due again after 30 seconds. No
database transaction is open during a request.

### Copies

| Rule                                                  | Reason                                                    |
| ----------------------------------------------------- | --------------------------------------------------------- |
| A higher event number replaces a lower one            | Events can arrive late, for example from a dead letter    |
| With the same number, the service's answer wins       | It contains more than the event                           |
| A ledger transaction never changes through an event   | Transactions are immutable                                |

## Rules

What a payment's status promises:

| Status                                                       | Expected in the ledger                       |
| ------------------------------------------------------------ | -------------------------------------------- |
| `COMPLETED`, `REFUND_PENDING`, `REFUNDED`                    | Exactly one matching transfer                |
| `REJECTED`, `FAILED`                                         | Nothing                                      |
| `FRAUD_REVIEW`                                               | Nothing while it is held                     |
| Everything else, also `MANUAL_REVIEW`                        | Perhaps a transfer, which the payment takes over soon |

A transfer matches if its ID, type, accounts, amount and currency are those of the payment. A
refund matches a reversal that undoes exactly this transfer.

### Outcomes

| Outcome        | Meaning                                                                         |
| -------------- | ------------------------------------------------------------------------------- |
| `MATCHED`      | Both services have the same                                                     |
| `EXPECTED`     | Correct without a counterpart, like a deposit or a rejected payment             |
| `PENDING`      | Not finished, or changed so recently that a difference can be normal delay      |
| `INCONCLUSIVE` | The services answered, but contradict themselves                                |
| `DISCREPANCY`  | Confirmed difference                                                            |

A payment in `MANUAL_REVIEW` without a transfer stays `PENDING` for as long as it takes. The
absence of a transfer [proves nothing](payment-recovery.md#not-found-is-not-failed).

### Discrepancies

| Type                            | Meaning                                                      | Severity |
| ------------------------------- | ------------------------------------------------------------ | -------- |
| `MISSING_LEDGER_POSTING`        | A completed payment without its transfer                     | Critical |
| `UNEXPECTED_LEDGER_POSTING`     | A transfer for a rejected or failed payment                  | Critical |
| `HELD_PAYMENT_WITH_POSTING`     | A transfer for a held payment                                | Critical |
| `DUPLICATE_LEDGER_POSTING`      | More than one transfer for a payment                         | Critical |
| `AMOUNT_MISMATCH`, `CURRENCY_MISMATCH`, `ACCOUNT_MISMATCH` | The transfer differs from the payment | Critical |
| `REVERSAL_MISMATCH`             | A reversal does not undo the refunded transfer               | Critical |
| `BALANCE_PROJECTION_MISMATCH`   | A stored balance is not the sum of its entries               | Critical |
| `UNBALANCED_JOURNAL`            | Debits and credits of a transaction differ                   | Critical |
| `NEGATIVE_CUSTOMER_BALANCE`     | A customer owes money                                        | Critical |
| `FUNDING_MISMATCH`              | Customers do not hold exactly what was deposited             | Critical |
| `MISSING_REVERSAL`              | A completed refund without its reversal                      | High     |
| `UNEXPECTED_REVERSAL`           | A reversal that no refund asked for                          | High     |
| `UNMATCHED_LEDGER_TRANSFER`     | A transfer that no payment knows                             | High     |
| `PENDING_PAYMENT_WITH_POSTING`  | A payment did not take over its transfer in time             | High     |
| `UNKNOWN_OR_INCONCLUSIVE`       | Two payments claim one transaction, or a service no longer knows a record that was reported | Medium |

An unmatched transfer that was reversed exactly has the severity `LOW`, and so has its
reversal. Together they changed no balance. They are still reported, because
nobody asked for them.

**Deposits are not orphaned payments.** They bring simulated money into the system and never
belong to a payment.

### Known historical exceptions

A ledger that was tried out before the payment service existed contains transfers without
payments. The examples of the [ledger guide](../api/ledger-service.md#try-it) create one and
reverse it. Such a pair leads to two findings of the severity `LOW` for the same money, which the
[summary](../api/reconciliation-service.md#summary) counts only once. An operator can
[acknowledge](#cases) them. They are never hidden or treated as matched.

## Runs

```mermaid
stateDiagram-v2
    [*] --> REQUESTED: Schedule or operator
    REQUESTED --> RUNNING: A worker takes the lease
    RUNNING --> INTERRUPTED: A service or the database failed
    INTERRUPTED --> RUNNING: 30 seconds later, at the same page
    RUNNING --> COMPLETED: Every record was examined
    RUNNING --> PARTIAL: A service was unavailable five times
    RUNNING --> FAILED: Unexpected error five times
    COMPLETED --> [*]
    PARTIAL --> [*]
    FAILED --> [*]
```

| Type          | Scope                                                                    | Default schedule |
| ------------- | ------------------------------------------------------------------------ | ---------------- |
| `INCREMENTAL` | What changed since the last completed run began, with 5 minutes overlap | Every 15 minutes |
| `FULL`        | Everything, plus records that are known here but were no longer returned | Every 24 hours, and at the first start |

A run works through these phases:

1. `PAYMENT_SCAN` and `LEDGER_SCAN` read both services page by page, up to a cutoff that is
   fixed at the start.
2. `LEDGER_CHECK` and `PAYMENT_CHECK` compare each of these records.
3. `INTEGRITY_CHECK` has the ledger recalculate its balances, its journal and its funding.
4. `FINDING_RECHECK` verifies older open findings again. A full run has already done so.

Each page is stored in one transaction together with the position after it. A run that is
interrupted, even by a crash, continues there and neither repeats nor skips a record. Only one page
is in memory. A page is found by its position after the last row and not by a page number, so
records that are added meanwhile do not move the others.

One run is active at a time. The database guarantees this with a unique index, for any number
of instances. A worker that stops loses its lease after two minutes, and another one takes
over. A worker that comes back too late can no longer store anything.

### Results

| Status      | Result                    | Meaning                                                      |
| ----------- | ------------------------- | ------------------------------------------------------------ |
| `COMPLETED` | `CLEAN`                   | Everything was examined and fits together                    |
| `COMPLETED` | `ACKNOWLEDGED_EXCEPTIONS` | The only differences were accepted by an operator            |
| `COMPLETED` | `UNDECIDED_RECORDS`       | Some records are still changing or have an open outcome      |
| `COMPLETED` | `DISCREPANCIES`           | There are open findings                                      |
| `PARTIAL`, `FAILED` | `INCOMPLETE`      | Not everything was examined. `notExamined` and `errorCode` say more |

The constraint `ck_reconciliation_runs_result` ties the result to the counters.

## Cases

Every finding gets one case, in the same transaction.

```mermaid
stateDiagram-v2
    [*] --> OPEN: Finding confirmed
    OPEN --> INVESTIGATING: Operator starts
    INVESTIGATING --> AWAITING_EVIDENCE: A recheck could not decide
    OPEN --> AWAITING_EVIDENCE: A recheck could not decide
    AWAITING_EVIDENCE --> INVESTIGATING: Operator continues, or a recheck decided
    OPEN --> RESOLVED: Evidence is consistent
    INVESTIGATING --> RESOLVED: Evidence is consistent
    AWAITING_EVIDENCE --> RESOLVED: Evidence is consistent
    OPEN --> ACKNOWLEDGED_EXCEPTION: Operator, no financial effect
    INVESTIGATING --> ACKNOWLEDGED_EXCEPTION: Operator, no financial effect
    AWAITING_EVIDENCE --> ACKNOWLEDGED_EXCEPTION: Operator, no financial effect
    RESOLVED --> OPEN: The difference is back
    ACKNOWLEDGED_EXCEPTION --> OPEN: The evidence changed
```

- **Nobody can resolve a case.** It is resolved when a verification no longer finds the
  difference. An operator can ask for one with *recheck*, but not choose its result.
- **Acknowledging** means "known, explained and without effect on any balance". It is possible
  only for a transfer without a payment that the ledger itself has reversed exactly, and for that
  reversal. The services are asked again first. If the evidence changes later, the case opens
  again.
- **History:** every step, including refused ones, is kept with its operator, reason and time.
  The database refuses to change or delete it.

Corrections happen where the data belongs: the payment service
[takes over a proven transfer](manual-review.md#unknown-outcomes), and a refund goes through
the normal refund workflow. The next verification then resolves the case.

## Consistency limits

- **No common moment.** The two services are asked one after the other. Two identical looks and
  the grace period make a false difference unlikely, but a snapshot across both databases does
  not exist.
- **Between runs, only announced changes are noticed.** A change made by hand in a database causes
  no event. A full run finds it, by default within 24 hours.
- **The copy is not evidence.** A record that a service has lost can be reported but not
  restored.
- **One ledger check reads the whole journal.** That is fine for a local system and would need
  daily closings or partitions with millions of entries.

## Outages

| Unavailable             | Effect                                                                          |
| ----------------------- | ------------------------------------------------------------------------------- |
| Kafka                   | Runs work as before, because they use the APIs. Events catch up later           |
| Payment or ledger service | Verifications wait. A run is interrupted, continues later or ends as `PARTIAL` |
| Reconciliation service  | Nothing else is affected. Events wait in Kafka for up to 7 days, and the first run closes any gap |
| `reconciliation_db`     | Consumers and workers wait and continue                                         |

An event that cannot be processed goes to a
[dead-letter topic](event-delivery-guarantees.md#the-reconciliation-service).

## Settings

| Environment variable                     | Default | Meaning                                              |
| ---------------------------------------- | ------- | ---------------------------------------------------- |
| `RECONCILIATION_GRACE_PERIOD`            | `2m`    | How long a difference may be normal delay            |
| `RECONCILIATION_VERIFICATION_ENABLED`    | `true`  | Whether events are verified                          |
| `RECONCILIATION_VERIFICATION_POLL_INTERVAL` | `5s` | How often the queue is checked                       |
| `RECONCILIATION_VERIFICATION_BATCH_SIZE` | `50`    | The most verifications per poll                      |
| `RECONCILIATION_VERIFICATION_RETRY_DELAY` | `30s`  | Delay after an outage                                |
| `RECONCILIATION_RUNS_ENABLED`            | `true`  | Whether this instance works on runs                  |
| `RECONCILIATION_INCREMENTAL_INTERVAL`    | `15m`   | Zero switches the schedule off                       |
| `RECONCILIATION_FULL_INTERVAL`           | `24h`   | Zero switches the schedule off                       |
| `RECONCILIATION_OVERLAP`                 | `5m`    | How far an incremental run goes back before the last one |
| `RECONCILIATION_PAGE_SIZE`               | `100`   | Records per request, at most 500                     |
| `RECONCILIATION_RUN_RETRY_DELAY`         | `30s`   | Delay before an interrupted run continues            |
| `RECONCILIATION_RUN_MAX_ATTEMPTS`        | `5`     | Failed attempts before a run gives up                |

## Metrics

Available at `http://localhost:8086/actuator/metrics/{name}`, counted since the start of the
service:

| Name                                             | Tags               | Meaning                               |
| ------------------------------------------------ | ------------------ | ------------------------------------- |
| `payengine.reconciliation.runs`                  | `type`, `status`   | Finished runs and their duration      |
| `payengine.reconciliation.records.examined`      | `source`           | Records that runs compared            |
| `payengine.reconciliation.records.inconclusive`  |                    | Records without a clear answer        |
| `payengine.reconciliation.discrepancies.confirmed` | `type`           | New and returned findings             |
| `payengine.reconciliation.cases.open`            |                    | Cases that wait for someone           |
| `payengine.reconciliation.events.consumed`       | `source`           | Events handled, without duplicates    |
| `payengine.reconciliation.events.duplicates`     | `source`           | Repeated events that were recognised  |
| `payengine.reconciliation.events.dead.lettered`  | `source`, `reason` | Events moved to a dead-letter topic   |
| `payengine.operator.actions`                     | `type`, `outcome`  | What operators did and were refused   |
| `payengine.operator.access.denied`               | `reason`           | Refused access to operator functions  |

No metric has a label with an ID or an amount.

## How it is tested

Discrepancies are produced only in temporary test databases and by a stub that plays both
services. The stub can drop records, change them between two requests, answer incompletely or
not at all. The tests cover every rule, events in either order, duplicates, interrupted and
competing runs, a crashed worker, and the constraints that keep results honest. No
constraint of a real service is ever switched off to create an example.
