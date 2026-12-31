# Ledger service database

The ledger service owns the `ledger_db` PostgreSQL database. No other service may
connect to it. See [ADR 003](../adr/003-service-database-ownership.md) for the
reasons.

## Tables

```mermaid
erDiagram
    ledger_accounts ||--|| account_balances : has
    ledger_accounts ||--o{ ledger_entries : "is posted to by"
    journal_transactions ||--|{ ledger_entries : "consists of"
    journal_transactions |o--o| journal_transactions : reverses
    journal_transactions ||--|| idempotency_records : "is claimed by"

    ledger_accounts {
        uuid id PK
        uuid external_account_id UK "wallets only"
        varchar account_code UK "funding account only"
        varchar account_type
        varchar normal_balance
        varchar currency
        timestamptz created_at
    }

    account_balances {
        uuid ledger_account_id PK, FK
        numeric balance
        varchar currency
        bigint version
        timestamptz updated_at
    }

    journal_transactions {
        uuid id PK
        uuid external_reference_id UK
        varchar transaction_type
        varchar currency
        numeric amount
        varchar description "optional"
        uuid reversal_of FK, UK "reversals only"
        timestamptz created_at
    }

    ledger_entries {
        uuid id PK
        bigint entry_number
        uuid journal_transaction_id FK
        uuid ledger_account_id FK
        varchar entry_type
        numeric amount
        varchar currency
        timestamptz created_at
    }

    idempotency_records {
        varchar idempotency_key PK
        varchar operation_type
        varchar request_fingerprint
        uuid journal_transaction_id FK, UK
        jsonb recorded_result
        timestamptz created_at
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

- Amounts are `NUMERIC(19, 2)`, which stores cents exactly.
- `external_account_id` is an ID from the account service. It has no foreign key
  because that service has its own database.
- `entry_number` orders each account's history. Its order across different accounts
  has no meaning, and gaps are normal.
- `outbox_events` holds the events that are published to Kafka. It has no foreign key, and
  some columns are left out here. See
  [Transactional outbox](../architecture/transactional-outbox.md#storing-an-event).
- The migrations create one account, `SYSTEM_FUNDING_USD`, which is the source of all
  simulated money.

## Workspaces

`workspace_id` is part of every table above and of every relation between them. An entry cannot name an account of
another workspace. Each workspace has a `SYSTEM_FUNDING_USD` account of its own, so each one adds up to zero by
itself.

The view `balance_discrepancies` obeys the workspace too. Without one, it is empty, which does **not** mean that
everything is right.

[Workspaces in the databases](workspaces.md) describes what all six databases have in common.

## Rules enforced by the database

The service checks requests first. The database repeats the financial rules, so a
bug in the service cannot commit an invalid ledger.

| Rule                                                      | Enforced by                                             |
| --------------------------------------------------------- | ------------------------------------------------------- |
| Debits and credits both equal the transaction's amount     | Deferred triggers `tr_journal_transactions_balanced` and `tr_ledger_entries_balanced` |
| Accounts, transactions and entries never change            | Triggers that reject `UPDATE`, `DELETE` and `TRUNCATE`  |
| Balances are never negative                                | `ck_account_balances_not_negative`                      |
| New balances start at zero                                 | Trigger `tr_account_balances_start_at_zero`             |
| Amounts are positive                                       | Check constraints on transactions and entries           |
| Only USD is used                                           | Check constraints on every table with a currency        |
| References are unique                                      | `uq_journal_transactions_external_reference_id`         |
| A transaction is reversed at most once                     | `uq_journal_transactions_reversal_of`                   |
| A reversal is the exact opposite of its original           | The deferred balance triggers                           |
| An account appears at most once in a transaction           | `uq_ledger_entries_transaction_account`                 |
| Idempotency keys are unique and belong to a transaction    | Primary key and foreign key of `idempotency_records`    |
| Every new transaction has its event                        | Deferred trigger `tr_journal_transactions_have_event`   |

### How unbalanced transactions are prevented

A transaction and its entries are inserted by separate statements, so they cannot
balance until the last one. The balance triggers are therefore *deferred*: PostgreSQL
runs them at commit. If the debits or credits differ from the transaction's amount,
the commit fails and everything is rolled back. This also rejects a transaction
without entries, and an entry added to a transaction that was already posted.

## Logins

| Login            | Used for             | Rights                                                                |
| ---------------- | -------------------- | --------------------------------------------------------------------- |
| `ledger_owner`   | Flyway migrations    | Owns the database and its tables                                      |
| `ledger_service` | Running the service  | Read and insert, and update only balances and the publication status of events |

The running service cannot delete or update history or change the schema. Neither
login can connect to `account_db`. The one exception is the [removal of a complete demo
workspace](workspaces.md#removal) after it has ended.

These protections guard against mistakes, not against an administrator. The owner
could still remove a trigger and then change history.

`account_balances` has no trigger that ties each update to an entry. The posting
engine is the only code that updates it, and the
[check below](#verify-the-ledger) detects any difference.

## Indexes

Primary keys and unique constraints create their own indexes. In addition,
`ux_ledger_entries_account_entry_number` supports listing an account's history from newest to
oldest, two partial indexes on `outbox_events` support the publisher and its metrics, and
`ix_journal_transactions_created_at` supports reading the whole journal in pages for reconciliation.

## Verify the ledger

The `balance_discrepancies` view recalculates every balance from its entries and
lists the ones that differ. An empty result means that they all match:

```bash
docker compose exec postgres sh -c 'PGOPTIONS="-c payengine.workspace=ALL" psql -U "$LEDGER_DB_USER" -d "$LEDGER_DB_NAME" -c "SELECT * FROM balance_discrepancies"'
```

The view reads the whole journal, so it is a diagnostic tool and not part of request
handling.

## Schema changes

Flyway applies the scripts in
[`db/migration`](../../services/ledger-service/src/main/resources/db/migration)
when the service starts. Add a new script for every change and never edit one that
has been applied. A new table also needs a grant for the service's login, as in
`V3__grant_runtime_access.sql`.
