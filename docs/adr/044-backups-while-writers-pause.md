# ADR 044: Backups while all writers pause

- **Status:** Accepted
- **Date:** 2027-01-01

## Context

Six databases belong together, but no transaction covers them. Six backups at different moments can show a completed payment
without its transfer. See [Six backups are not one backup](../deployment/backup-and-restore.md#six-backups-are-not-one-backup).

## Decision

- **Docker pauses Nginx, waits for unfinished work, and then pauses all services** for the seconds of `pg_dump`. Consumers,
  recovery, outbox, cleanup and reconciliation are in the same programs and stop with them.
- **Pausing and not stopping.** Requests wait and are then answered. Starting seven Java programs again would take a minute.
- **`pg_dump` for each database.** Its files can be restored one by one, by a newer PostgreSQL, and into other names.
- **Events are sent again from the outbox.** Kafka is not part of a backup. Consumers ignore what they already know.
- **A backup is good when it was restored.** `test` does that without a network and compares rows and money.
- **Restoring only into an empty deployment.** There is no option to overwrite.

## Alternatives considered

- **Six backups without a pause, and recovery repairs the rest:** works for most differences, but not for a payment that is
  newer than the ledger.
- **A physical copy of the whole server (`pg_basebackup`), and WAL archiving:** one moment for all databases without a pause, and a
  restoration to any second. It is the right step for real money. It needs a place for the archive, which does not exist yet, and
  can restore only everything at once. A moment in the WAL would also cut payments that are being processed, which recovery
  handles.
- **A snapshot of the disk:** also one moment, but only at a cloud, and not testable here.

## Consequences

- Visitors wait for a few seconds once a day. The pause grows with the data. With gigabytes, this must be replaced.
- If the program is killed in this moment, the containers stay paused. The next backup wakes them first, and the alert
  `ServiceDown` tells it before that.
