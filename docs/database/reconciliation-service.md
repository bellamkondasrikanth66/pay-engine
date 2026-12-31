# Reconciliation service database

The reconciliation service owns the `reconciliation_db` PostgreSQL database. No other service may
connect to it, and the reconciliation service connects to no other. See
[ADR 003](../adr/003-service-database-ownership.md) for the reasons.

Nothing in here is financial data. Copies of payments and transactions could be deleted and
read again. Findings, cases, runs and operator actions are the service's own records.

## Tables

```mermaid
erDiagram
    payment_snapshots ||--o{ refund_snapshots : "is refunded by"
    reconciliation_findings ||--|| investigation_cases : "is handled in"
    investigation_cases ||--|{ case_history : "remembers"
    operator_actions |o--o| case_history : "caused"
    test_runs ||--|{ test_run_postings : "has posted"
    test_run_postings |o--o{ reconciliation_findings : "proves origin of"

    payment_snapshots {
        uuid payment_id PK
        varchar payment_reference
        uuid source_account_id
        uuid destination_account_id
        numeric amount
        varchar currency
        varchar status
        uuid ledger_reference_id
        uuid ledger_transaction_id
        bigint event_sequence
        boolean from_event
        uuid scanned_by_run
        varchar outcome "latest verification"
        timestamptz verified_at
        timestamptz evidence_at
    }

    refund_snapshots {
        uuid refund_id PK
        uuid payment_id FK
        varchar status
        numeric amount
        uuid ledger_reference_id
        uuid original_ledger_transaction_id
        uuid ledger_reversal_id
        bigint event_sequence
    }

    ledger_snapshots {
        uuid transaction_id PK
        uuid reference_id
        varchar transaction_type
        uuid debited_account_id "null for a system account"
        uuid credited_account_id "null for a system account"
        numeric amount
        varchar currency
        uuid reversal_of
        timestamptz posted_at
        uuid event_id
        uuid scanned_by_run
        varchar outcome "latest verification"
        timestamptz verified_at
        timestamptz evidence_at
    }

    verification_queue {
        varchar subject_type PK
        uuid subject_id PK
        timestamptz due_at
        integer attempts
        uuid ticket
    }

    processed_events {
        varchar consumer_name PK
        uuid event_id PK
        varchar event_type
        uuid aggregate_id
        bigint aggregate_sequence
        timestamptz processed_at
    }

    ledger_integrity {
        smallint id PK "always 1"
        boolean consistent
        bigint accounts_checked
        bigint transactions_checked
        numeric system_funding
        numeric customer_liabilities
        timestamptz evidence_at
    }

    reconciliation_findings {
        uuid id PK
        varchar finding_type UK
        varchar subject_type UK
        uuid subject_id UK
        uuid item_id UK
        varchar severity
        varchar status
        varchar category "generated"
        uuid test_run_id FK "null without proof"
        varchar expected_value
        varchar observed_value
        varchar evidence
        numeric amount
        uuid root_id "same money"
        boolean reversed_exactly
        integer occurrences
        timestamptz first_detected_at
        timestamptz last_verified_at
        timestamptz resolved_at
        bigint version
    }

    investigation_cases {
        uuid id PK
        varchar case_reference UK
        uuid finding_id FK, UK
        varchar severity
        varchar status
        varchar resolution "when closed"
        integer times_reopened
        timestamptz opened_at
        timestamptz closed_at
        bigint version
    }

    case_history {
        bigint recorded_order PK
        uuid case_id FK
        varchar entry_type
        varchar previous_status
        varchar new_status
        varchar operator "null for the service itself"
        uuid action_id FK
        varchar detail
        timestamptz occurred_at
    }

    operator_actions {
        uuid action_id PK
        varchar action_type
        uuid target_id
        varchar operator
        varchar reason
        varchar outcome
        varchar refusal_code
        timestamptz occurred_at
    }

    test_runs {
        uuid id PK
        varchar test_class
        varchar source_commit
        varchar report_name
        varchar report_sha256 UK
        timestamptz started_at
        timestamptz finished_at
        varchar registered_by
        timestamptz registered_at
    }

    test_run_postings {
        uuid test_run_id PK, FK
        uuid transaction_id PK
        uuid reference_id
        varchar transaction_type
        timestamptz logged_at
        jsonb log_line
    }

    reconciliation_runs {
        uuid id PK
        varchar run_type
        varchar triggered_by
        varchar status
        varchar result
        timestamptz scan_from
        timestamptz cutoff
        varchar phase
        varchar phase_cursor
        integer payments_examined
        integer transactions_examined
        integer not_examined
        integer open_findings
        uuid lease_owner
        timestamptz lease_until
        integer failed_attempts
        varchar error_code
        timestamptz finished_at
    }
```

Some columns are left out. Payments, transactions and accounts belong to other services, so their
IDs have no foreign keys. A finding can also be about something of which there is no copy.

`ledger_snapshots` deliberately has no unique `reference_id`. Two transactions with one reference
would be an error in the ledger, and this service has to be able to store what it detects.

### Columns with a special purpose

| Column                       | Purpose                                                                       |
| ---------------------------- | ----------------------------------------------------------------------------- |
| `event_sequence`, `from_event` | Decide which of two versions of a payment is newer and more complete        |
| `evidence_at`                | When the services were asked. A slower, older verification cannot replace a newer result |
| `scanned_by_run`             | Shows which records a full scan did not return                                |
| `ticket`                     | Changes with every event, so a worker removes only what it has really verified |
| `root_id`                    | Findings about the same money, which is then counted only once                |
| `category`                   | Generated from type, status and `test_run_id`, so it always fits them         |
| `log_line`                   | The original line of the report, which proves the other columns               |
| `phase`, `phase_cursor`      | Where an interrupted run continues                                            |

## Workspaces

`workspace_id` is part of every table above except `test_runs` and `test_run_postings`, and of every relation between
them. Every workspace has its own runs, findings and check of the ledger, and at most one active run.

[Workspaces in the databases](workspaces.md) describes what all six databases have in common.

## Rules enforced by the database

| Rule                                                             | Enforced by                                        |
| ---------------------------------------------------------------- | -------------------------------------------------- |
| An event is processed once                                       | Primary key of `processed_events`                  |
| A difference has one finding, however often it is seen           | `uq_reconciliation_findings_identity`              |
| Every finding has exactly one case                               | `uq_investigation_cases_finding` and the deferred trigger `tr_finding_has_case` |
| A case is resolved exactly while its finding is                  | Deferred trigger `tr_case_follows_evidence`        |
| Only an exactly reversed transfer, its reversal or a proven test artifact is acknowledged | `ck_reconciliation_findings_acknowledged` |
| A test artifact is an inconclusive ledger transaction            | `ck_reconciliation_findings_acknowledged`          |
| The report of the test run names exactly this transaction        | `fk_reconciliation_findings_test_run`              |
| An acknowledgement needs a recorded operator action of its own kind | Deferred trigger `tr_case_follows_evidence`     |
| Only one run is active in each workspace                         | `ux_reconciliation_runs_one_active`                |
| Every examined record is counted with exactly one outcome        | `ck_reconciliation_runs_counts`                    |
| A run with gaps, open findings or undecided records is never `CLEAN` | `ck_reconciliation_runs_result`                |
| Case history, operator actions and test runs never change        | Triggers that reject `UPDATE`, `DELETE` and `TRUNCATE` |

## Logins

| Login                    | Used for            | Rights                                                                |
| ------------------------ | ------------------- | --------------------------------------------------------------------- |
| `reconciliation_owner`   | Flyway migrations, `register-test-run.sh` | Owns the database and its tables                |
| `reconciliation_service` | Running the service | Read and insert. Update everything except history, actions and processed events. Delete only from the queue. Test runs can only be read |

Only the owner can execute the function `register_test_run`, which reads the transactions from a
report. The service, and therefore every operator, can use the proof but not create it.

## Indexes

| Index                                                        | Supports                                         |
| ------------------------------------------------------------ | ------------------------------------------------ |
| `ix_payment_snapshots_reference`, `ix_payment_snapshots_transaction` | Finding the payment of a transaction     |
| `ix_refund_snapshots_reference`, `ix_refund_snapshots_reversal` | Finding the refund of a reversal              |
| `ix_ledger_snapshots_reference`, `ix_ledger_snapshots_reversal_of` | Finding a payment's transactions           |
| `ix_payment_snapshots_run`, `ix_ledger_snapshots_run`        | The records of one run, in order                 |
| `ix_verification_queue_due`                                  | The verification worker                          |
| `ix_reconciliation_findings_status`, `ix_reconciliation_findings_payment`, `ix_reconciliation_findings_reference` | Lists of findings |
| `ix_reconciliation_findings_category`                        | Lists by category, and the summary               |
| `ix_test_run_postings_transaction`                           | Finding the test runs that name a transaction    |
| `ix_investigation_cases_status`, `ix_case_history_case`      | Lists of cases, and one case's history           |

## Inspect the local database

List open findings:

```bash
docker compose exec postgres sh -c 'PGOPTIONS="-c payengine.workspace=ALL" psql -U "$RECONCILIATION_DB_USER" -d "$RECONCILIATION_DB_NAME" -c "SELECT finding_type, severity, amount, observed_value FROM reconciliation_findings WHERE status = '"'CONFIRMED'"' ORDER BY first_detected_at DESC LIMIT 10"'
```

## Schema changes

Flyway applies the scripts in
[`db/migration`](../../services/reconciliation-service/src/main/resources/db/migration)
when the service starts. Add a new script for every change and never edit one that has been
applied. A new table needs a grant for the service's login.
