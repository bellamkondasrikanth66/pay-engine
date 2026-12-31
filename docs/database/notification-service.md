# Notification service database

The notification service owns the `notification_db` PostgreSQL database. No other service may
connect to it. See [ADR 003](../adr/003-service-database-ownership.md) for the reasons.

## Tables

```mermaid
erDiagram
    processed_events {
        varchar consumer_name PK
        uuid event_id PK
        varchar event_type
        uuid aggregate_id
        bigint aggregate_sequence
        timestamptz processed_at
    }

    notifications {
        uuid id PK
        uuid event_id
        uuid account_id
        uuid payment_id
        uuid refund_id "refunds only"
        varchar notification_type
        varchar channel
        varchar title
        varchar message
        varchar status
        varchar correlation_id
        timestamptz occurred_at
        timestamptz created_at
        timestamptz read_at "when read"
    }
```

`processed_events` has a row for every event that was handled, also if it led to no
notification. The two tables are written in one transaction.
[Event delivery guarantees](../architecture/event-delivery-guarantees.md#duplicates) explains
how this prevents duplicates.

Accounts, payments and refunds belong to other services, so their IDs have no foreign keys.

## Workspaces

`workspace_id` is part of both tables.

[Workspaces in the databases](workspaces.md) describes what all six databases have in common.

## Rules enforced by the database

| Rule                                                             | Enforced by                                    |
| ---------------------------------------------------------------- | ---------------------------------------------- |
| An event is processed once for each consumer                     | Primary key of `processed_events`              |
| An account gets one notification per event, type and channel     | `uq_notifications_event_recipient`             |
| Only known types, channels and statuses are stored               | Check constraints                              |
| A notification has a reading time exactly if it is read          | `ck_notifications_read`                        |

## Logins

| Login                  | Used for            | Rights                                                          |
| ---------------------- | ------------------- | --------------------------------------------------------------- |
| `notification_owner`   | Flyway migrations   | Owns the database and its tables                                |
| `notification_service` | Running the service | Read, insert, and update only `status` and `read_at`            |

The running service cannot change a notification's text or recipient, forget a processed
event or delete anything.

## Indexes

| Index                              | Supports                                          |
| ---------------------------------- | ------------------------------------------------- |
| `ix_notifications_created`         | The general list, newest first                    |
| `ix_notifications_account_created` | One account's list, newest first                  |
| `ix_processed_events_aggregate`    | Finding later events of the same payment          |

## Inspect the local database

Show the latest notifications:

```bash
docker compose exec postgres sh -c 'PGOPTIONS="-c payengine.workspace=ALL" psql -U "$NOTIFICATION_DB_USER" -d "$NOTIFICATION_DB_NAME" -c "SELECT created_at, notification_type, message FROM notifications ORDER BY created_at DESC LIMIT 10"'
```

## Schema changes

Flyway applies the scripts in
[`db/migration`](../../services/notification-service/src/main/resources/db/migration)
when the service starts. Add a new script for every change and never edit one that has been
applied. A new table or updated column needs a grant for the service's login.
