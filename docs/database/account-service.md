# Account service database

The account service owns the `account_db` PostgreSQL database. No other service
may connect to it. See
[ADR 003](../adr/003-service-database-ownership.md) for the reasons.

## Tables

```mermaid
erDiagram
    customers ||--o{ accounts : owns
    accounts ||--o| wallet_requests : needs

    customers {
        uuid id PK
        varchar first_name
        varchar last_name
        varchar email UK
        timestamptz created_at
        timestamptz updated_at
        bigint version
    }

    accounts {
        uuid id PK
        varchar account_number UK
        uuid customer_id FK
        varchar account_type
        varchar currency
        varchar status
        timestamptz created_at
        timestamptz updated_at
        bigint version
    }

    wallet_requests {
        uuid account_id PK, FK
        varchar correlation_id
        integer attempt_count
        timestamptz requested_at
        timestamptz next_attempt_at "until completed"
        timestamptz completed_at
        varchar last_error
    }
```

Every column of customers and accounts is required. There are deliberately no balance, transaction or ledger
columns, because the ledger service owns financial data.

`wallet_requests` remembers which accounts still need a [wallet in the ledger](../adr/025-automatic-wallets.md). It says
that a wallet was asked for and confirmed, and nothing about its content. Accounts from before this table have no
row in it.

## Workspaces

`workspace_id` is part of every table above and of every relation between them. So the same email address can exist
once in each workspace.

These tables belong to the [demo](../architecture/demo-workspaces.md):

| Table             | Content                                                                                                  |
| ----------------- | -------------------------------------------------------------------------------------------------------- |
| `demo_workspaces` | One row for each demo workspace: status, stage, both ends, and the next work for the worker. This is the only truth about how many exist |
| `workspace_usage` | How many customers and accounts a visitor has created                                                    |
| `simulation_labs` | Which second workspace holds the simulated payments of a visitor                                         |
| `simulation_runs` | One row for each run of the [Simulation Lab](../architecture/simulation-lab.md): status, next work for a worker, and the evidence as JSON |
| `simulation_steps` | What a run has done and observed, in order. A worker that continues a run reads the outcomes here     |

[Workspaces in the databases](workspaces.md) describes what all six databases have in common.

## Rules enforced by the database

The service validates requests first. These constraints protect the data if that
validation is bypassed or two requests race.

| Constraint                         | Rule                                                 |
| ---------------------------------- | ---------------------------------------------------- |
| `uq_customers_email`               | Email addresses are unique within a workspace        |
| `ck_customers_email_normalized`    | Emails are lowercase, trimmed and not empty          |
| `ck_customers_first_name_not_blank` | First names are not blank                            |
| `ck_customers_last_name_not_blank` | Last names are not blank                             |
| `uq_accounts_account_number`       | Account numbers are unique                           |
| `ck_accounts_account_number`       | Account numbers are `PE` followed by 12 digits       |
| `fk_accounts_customer`             | Every account belongs to an existing customer        |
| `ck_accounts_account_type`         | Type is `CHECKING` or `SAVINGS`                      |
| `ck_accounts_currency`             | Currency is `USD`                                    |
| `ck_accounts_status`               | Status is `ACTIVE` or `FROZEN`                       |
| `pk_wallet_requests`               | An account asks for one wallet                       |
| `ck_demo_workspaces_status`        | Only unfinished demo workspaces have work for the worker |
| `uq_demo_workspaces_launch_key`, `uq_demo_workspaces_replaces` | A repeated launch or reset creates nothing |
| `ux_simulation_runs_unfinished`    | A workspace has one unfinished simulation at most    |
| `uq_simulation_runs_key`           | The same idempotency key starts one run              |
| `uq_simulation_steps_name`         | A step of a run is recorded once                     |
| `ck_simulation_runs_status`        | A run is finished, or it has a time for its next work |
| `ck_simulation_runs_not_in_development` | The development workspace has no simulations    |
| `tr_simulation_runs_stay_finished` | The result of a run never changes                    |
| `ck_wallet_requests_open_or_completed` | A request is completed or has a time for its next attempt |

## Indexes

Primary keys and unique constraints create their own indexes. These support
lists and workers:

| Index                                | Supports                                               |
| ------------------------------------ | ------------------------------------------------------ |
| `ix_accounts_customer_id_created_at` | One customer's accounts, and the foreign key           |
| `ix_accounts_created_at`             | All accounts in the default order                      |
| `ix_wallet_requests_due`             | Requests that are not completed, by their next attempt |
| `ix_simulation_runs_due`             | Simulations with work for a worker                     |
| `ix_simulation_runs_history`         | The runs of a workspace, latest first                  |

`status` and `account_type` have no index. Each has only two values, so an index
would rarely be faster than the ones above.

## Concurrency

- **Duplicate emails:** the service does not check for an existing email before
  inserting, because two simultaneous requests could both pass. The unique
  constraint decides, and the losing request receives `409 DUPLICATE_EMAIL`.
- **Account numbers:** numbers are random. If one is already taken, the service
  tries again with a new number in a new transaction, up to five times.
- **Updates:** `version` provides optimistic locking. An update succeeds only if
  the row still has the version that was read.
- **Wallet requests:** an instance claims one with `FOR UPDATE SKIP LOCKED` and a lease, and calls the ledger
  service after that transaction has ended.
- **Simulations:** workers use the same kind of lease. The number of the attempt is part of every update, so a worker
  that lost its lease cannot overwrite the work of the next one. Starting a run takes a lock that makes simultaneous
  starts count correctly.

## Schema changes

Flyway applies the scripts in
[`db/migration`](../../services/account-service/src/main/resources/db/migration)
when the service starts. Hibernate only checks that its entities match the schema
and never changes it.

- Add a new script, such as `V7__describe_the_change.sql`, for every change.
- Never edit a script that has been applied. Flyway detects the change and the
  service will not start.

## Inspect the local database

```bash
docker compose exec postgres sh -c 'psql -U "$ACCOUNT_DB_USER" -d "$ACCOUNT_DB_NAME" -c "\d accounts"'
```

Which accounts are still waiting for their wallet, and why:

```bash
docker compose exec postgres sh -c 'PGOPTIONS="-c payengine.workspace=ALL" psql -U "$ACCOUNT_DB_USER" -d "$ACCOUNT_DB_NAME" -c "SELECT account_id, attempt_count, next_attempt_at, last_error FROM wallet_requests WHERE completed_at IS NULL"'
```
