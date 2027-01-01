# Payment service database

The payment service owns the `payment_db` PostgreSQL database. No other service may
connect to it. See [ADR 003](../adr/003-service-database-ownership.md) for the
reasons.

## Tables

```mermaid
erDiagram
    payments ||--|{ payment_status_history : "changes status in"
    payments ||--o{ payment_attempts : "calls services in"
    payments ||--o{ refunds : "is refunded by"
    refunds |o--o{ payment_attempts : "calls services in"
    payments |o--|| payment_idempotency : "was requested with"
    refunds |o--|| payment_idempotency : "was requested with"
    payments ||--o{ operator_actions : "is reviewed in"
    operator_actions ||--o| payment_approvals : "gives"
    payments |o--o| payment_approvals : "is sent with"

    payments {
        uuid id PK
        varchar payment_reference UK
        uuid source_account_id
        uuid destination_account_id
        numeric amount
        varchar currency
        varchar description "optional"
        varchar status
        uuid ledger_reference_id UK
        varchar ledger_idempotency_key UK
        uuid ledger_transaction_id UK "after completion"
        boolean fraud_screening_required
        uuid fraud_assessment_id UK "after screening"
        varchar fraud_decision
        integer fraud_risk_score
        varchar fraud_risk_level
        varchar[] fraud_triggered_rules
        timestamptz fraud_assessed_at
        uuid fraud_approval_id FK "after an approval"
        timestamptz fraud_approval_expires_at
        varchar failure_code
        varchar failure_reason
        integer retry_count
        timestamptz next_retry_at
        uuid lease_owner
        timestamptz lease_expires_at
        timestamptz unconfirmed_submission_at
        varchar correlation_id
        timestamptz created_at
        timestamptz updated_at
        timestamptz completed_at
        bigint version
    }

    refunds {
        uuid id PK
        varchar refund_reference UK
        uuid payment_id FK
        uuid original_ledger_transaction_id
        numeric amount
        varchar currency
        varchar reason
        varchar status
        uuid ledger_reference_id UK
        varchar ledger_idempotency_key UK
        uuid ledger_reversal_id UK "after completion"
        varchar failure_code
        varchar failure_reason
        integer retry_count
        timestamptz next_retry_at
        uuid lease_owner
        timestamptz lease_expires_at
        timestamptz unconfirmed_submission_at
        varchar correlation_id
        timestamptz created_at
        timestamptz updated_at
        timestamptz completed_at
        bigint version
    }

    payment_status_history {
        bigint id PK
        uuid payment_id FK
        varchar previous_status "null for the first"
        varchar new_status
        varchar reason_code
        varchar description
        varchar correlation_id
        timestamptz occurred_at
    }

    payment_attempts {
        bigint id PK
        uuid payment_id FK
        uuid refund_id FK "refunds only"
        varchar operation_type
        integer attempt_number
        varchar outcome
        integer response_status
        varchar error_code
        bigint duration_ms
        timestamptz started_at
        timestamptz finished_at
    }

    payment_idempotency {
        varchar idempotency_key PK
        varchar operation_type
        varchar request_fingerprint
        uuid payment_id FK, UK
        uuid refund_id FK, UK
        timestamptz created_at
    }

    operator_actions {
        uuid action_id PK
        bigint recorded_order
        varchar action_type
        uuid payment_id FK
        uuid refund_id FK "refunds only"
        varchar operator
        varchar reason
        varchar outcome
        varchar refusal_code
        varchar previous_status
        varchar new_status
        varchar fraud_decision
        uuid ledger_transaction_id "what the ledger answered"
        timestamptz occurred_at
    }

    payment_approvals {
        uuid id PK, FK
        uuid payment_id FK
        uuid fraud_assessment_id
        varchar fraud_decision "always REVIEW"
        uuid source_account_id
        uuid destination_account_id
        numeric amount
        varchar currency
        uuid ledger_reference_id
        varchar operator
        timestamptz approved_at
        timestamptz expires_at
    }

    outbox_events {
        uuid id PK
        varchar aggregate_type
        uuid aggregate_id
        bigint aggregate_sequence
        varchar event_type
        jsonb payload
        varchar status
        integer attempt_count
        timestamptz next_attempt_at
        timestamptz published_at
    }
```

`outbox_events` holds the events that are published to Kafka. It has no foreign keys, because
the shared outbox code knows nothing about payments. Some of its columns are left out here;
[Transactional outbox](../architecture/transactional-outbox.md#storing-an-event) lists them all.

Account, ledger and assessment IDs belong to other services, so they have no foreign keys.

### Fraud screening

The columns that start with `fraud_` are a copy of the fraud service's answer. They are written
once, together with the status that follows from the decision. `fraud_screening_required` is
false only for payments that had already been sent to the ledger when screening was introduced.
See [Fraud detection engine](../architecture/fraud-detection-engine.md).

### Operator reviews

`operator_actions` holds everything that operators did or were refused. `payment_approvals`
repeats the details of the payment that an approval was given for. The foreign key
`fk_payments_fraud_approval` covers all of them, so an approval cannot be used for another payment
or after a change. See [Manual review](../architecture/manual-review.md).

### Columns that support recovery

| Column                      | Purpose                                                              |
| --------------------------- | -------------------------------------------------------------------- |
| `ledger_reference_id`, `ledger_idempotency_key` | Identify the ledger request. Chosen once and never changed |
| `next_retry_at`             | When waiting work is due                                             |
| `lease_owner`, `lease_expires_at` | Which worker is processing it, and until when                  |
| `retry_count`               | How often recovery has taken it up                                   |
| `unconfirmed_submission_at` | When the latest ledger request without a known outcome was sent      |

[Payment recovery](../architecture/payment-recovery.md) explains how they are used.

`payment_attempts` records calls that finished. A call that was interrupted by a crash
leaves no row, but the status `PROCESSING` and `unconfirmed_submission_at` show that a
ledger request may have been sent.

## Workspaces

`workspace_id` is part of every table above and of every relation between them. An idempotency key belongs to its
workspace, so two visitors can use the same one.

The table `workspace_usage` counts how many payments a visitor has made. The count changes in the transaction that
stores the payment, so simultaneous requests cannot exceed the [limit](../adr/032-demo-limits.md). Simulations take their payments from the same counter.
`simulation_reservations` remembers which runs have done so, so that a repeated request counts only once.

[Workspaces in the databases](workspaces.md) describes what all six databases have in common.

## Rules enforced by the database

| Rule                                                        | Enforced by                                       |
| ----------------------------------------------------------- | ------------------------------------------------- |
| Every status change has a history entry                     | Deferred trigger `tr_payments_status_has_history` |
| Every payment and refund has an idempotency record          | Deferred triggers `tr_payments_have_idempotency_record` and `tr_refunds_have_idempotency_record` |
| History, attempts, idempotency records, operator actions and approvals never change | Triggers that reject `UPDATE`, `DELETE` and `TRUNCATE` |
| A completed payment has its ledger transaction              | `ck_payments_completion`                          |
| Rejected, failed and unclear work has a reason              | `ck_payments_failure`, `ck_refunds_failure`       |
| Unfinished work can always be found, and finished work is never picked up | `ck_payments_recoverable`, `ck_refunds_recoverable` |
| An unanswered ledger request is never called rejected or failed | `ck_payments_no_contradiction`, `ck_refunds_no_contradiction` |
| No payment goes to the ledger without `ALLOW`, or `REVIEW` with an approval | `ck_payments_screened`         |
| An approval fits exactly one payment and its details        | `fk_payments_fraud_approval`                      |
| A blocked payment can never be approved                     | `ck_payment_approvals_decision`                   |
| An approval is given only to a held payment and does not outlive its time | Trigger `tr_payments_fraud_approval_use` |
| A payment leaves a review only with a recorded action       | Deferred trigger `tr_payments_review_has_action`  |
| A refund leaves `MANUAL_REVIEW` only with its reversal as evidence | Deferred trigger `tr_refunds_review_has_action` |
| A payment is rejected in a review at most once              | `ux_operator_actions_one_rejection`               |
| A decision and the payment's status agree                   | `ck_payments_fraud_outcome`                       |
| An assessment is stored completely or not at all            | `ck_payments_fraud_assessment`                    |
| A stored assessment never changes                           | Trigger `tr_payments_fraud_assessment_immutable`  |
| A held payment was never sent to the ledger                 | `ck_payments_held_before_ledger`                  |
| A payment has at most one refund that succeeded or might    | `ux_refunds_one_per_payment`                      |
| References and ledger identifiers are unique                | Unique constraints                                |
| Events of one payment have a unique order                   | `uq_outbox_events_sequence`                       |
| Waiting events can always be found                          | `ck_outbox_events_due`                            |
| Amounts are positive, in USD and between two accounts       | Check constraints                                 |

The allowed status changes are defined in Java, in `PaymentStatus` and
`RefundStatus`, and not repeated in SQL. `version` provides optimistic locking.

`payments.controlled_failure` is set only for some payments of the
[Simulation Lab](../adr/034-controlled-failures.md). `ck_payments_controlled_failure` keeps it out of the development
workspace, and the service has no right to change it later.

## Logins

| Login             | Used for            | Rights                                                                  |
| ----------------- | ------------------- | ----------------------------------------------------------------------- |
| `payment_owner`   | Flyway migrations   | Owns the database and its tables                                        |
| `payment_service` | Running the service | Read, insert, and update only columns that describe progress            |

The running service cannot delete anything by itself. It also cannot change a payment's accounts,
amount or ledger identifiers, so a retry cannot turn into a different transfer, and it cannot
exempt a stored payment from the fraud screening. In
`outbox_events`, it can update only the columns that describe publication.

## Differences from a simpler design

- `payment_idempotency` has two foreign keys instead of one general resource ID, so the
  database can check that the resource exists.
- Refunds have the states `RETRY_SCHEDULED` and `FAILED` in addition to those that
  clients care about most. They keep "certainly not refunded" separate from "unknown".
- Due work is found through one expression, `COALESCE(lease_expires_at, next_retry_at)`,
  so one small partial index covers both scheduled and abandoned work.

## Indexes

| Index                                                       | Supports                                |
| ----------------------------------------------------------- | --------------------------------------- |
| `ix_payments_due`, `ix_refunds_due`                         | The recovery worker; unfinished work only |
| `ix_payments_created_at`                                    | The default order and date filters      |
| `ix_payments_source_account`, `ix_payments_destination_account` | One account's payments              |
| `ix_payments_status`                                        | Payments with one status                |
| `ix_payments_under_review`                                  | What waits for an operator              |
| `ix_operator_actions_payment`, `ix_payment_approvals_payment` | One payment's reviews                 |
| `ix_payments_scan_created`, `ix_payments_scan_updated`      | Reading all or changed payments, for reconciliation |
| `ix_refunds_payment`                                        | One payment's refunds                   |
| `ix_payment_status_history_payment`                         | One payment's history                   |
| `ix_outbox_events_due`, `ix_outbox_events_unpublished`      | The outbox publisher and its metrics    |

## Inspect the local database

List work that is unfinished or needs a person:

```bash
docker compose exec postgres sh -c 'PGOPTIONS="-c payengine.workspace=ALL" psql -U "$PAYMENT_DB_USER" -d "$PAYMENT_DB_NAME" -c "SELECT payment_reference, status, retry_count, next_retry_at, failure_code FROM payments WHERE next_retry_at IS NOT NULL OR lease_owner IS NOT NULL OR status IN ('"'MANUAL_REVIEW', 'FRAUD_REVIEW'"')"'
```

## Schema changes

Flyway applies the scripts in
[`db/migration`](../../services/payment-service/src/main/resources/db/migration)
when the service starts. Add a new script for every change and never edit one that
has been applied. New columns that the service updates need a grant, as in
`V2__protect_payment_records.sql`.
