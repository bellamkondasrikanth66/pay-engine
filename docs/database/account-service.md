# Account service database

The account service owns the `account_db` PostgreSQL database. No other service
may connect to it. See
[ADR 003](../adr/003-service-database-ownership.md) for the reasons.

## Tables

```mermaid
erDiagram
    customers ||--o{ accounts : owns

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
```

Every column is required. There are deliberately no balance, transaction or ledger
columns, because the ledger service owns financial data.

## Rules enforced by the database

The service validates requests first. These constraints protect the data if that
validation is bypassed or two requests race.

| Constraint                         | Rule                                                 |
| ---------------------------------- | ---------------------------------------------------- |
| `uq_customers_email`               | Email addresses are unique                           |
| `ck_customers_email_normalized`    | Emails are lowercase, trimmed and not empty          |
| `ck_customers_first_name_not_blank` | First names are not blank                            |
| `ck_customers_last_name_not_blank` | Last names are not blank                             |
| `uq_accounts_account_number`       | Account numbers are unique                           |
| `ck_accounts_account_number`       | Account numbers are `PE` followed by 12 digits       |
| `fk_accounts_customer`             | Every account belongs to an existing customer        |
| `ck_accounts_account_type`         | Type is `CHECKING` or `SAVINGS`                      |
| `ck_accounts_currency`             | Currency is `USD`                                    |
| `ck_accounts_status`               | Status is `ACTIVE` or `FROZEN`                       |

## Indexes

Primary keys and unique constraints create their own indexes. Two more support
listing accounts:

| Index                                | Supports                                               |
| ------------------------------------ | ------------------------------------------------------ |
| `ix_accounts_customer_id_created_at` | One customer's accounts, and the foreign key           |
| `ix_accounts_created_at`             | All accounts in the default order                      |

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

## Schema changes

Flyway applies the scripts in
[`db/migration`](../../services/account-service/src/main/resources/db/migration)
when the service starts. Hibernate only checks that its entities match the schema
and never changes it.

- Add a new script, such as `V3__describe_the_change.sql`, for every change.
- Never edit a script that has been applied. Flyway detects the change and the
  service will not start.

## Inspect the local database

```bash
docker compose exec postgres sh -c 'psql -U "$ACCOUNT_DB_USER" -d "$ACCOUNT_DB_NAME" -c "\d accounts"'
```
