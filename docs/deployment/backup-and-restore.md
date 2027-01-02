# Backup, restoration and disasters

```bash
./scripts/backup.sh create            # one moment of all six databases
./scripts/backup.sh list
./scripts/backup.sh test NAME     # restores it into a temporary database and checks the money
./scripts/backup.sh restore NAME  # only into a new deployment
./scripts/backup.sh prune             # shows what is old, and deletes nothing
```

`DEPLOY_HOME` chooses the deployment, as everywhere. Backups stay on this computer, in `.deploy/backups/`, or in the
folder of `BACKUP_FOLDER`. Nothing is sent anywhere.

## Six backups are not one backup

`pg_dump` shows one database as it was at one moment. Six of them, one after the other, show six moments:

| Time | What happens                         | In the backup                       |
| ---- | ------------------------------------ | ----------------------------------- |
| 1    | `pg_dump` of `payment_db`            | The payment is being processed      |
| 2    | The ledger moves the money           |                                     |
| 3    | `pg_dump` of `ledger_db`             | The money has moved                 |

PayEngine has no transaction across services, so PostgreSQL cannot prevent that. A real payment would be repaired by
[recovery](../architecture/payment-recovery.md), but the opposite order would show a completed payment without money,
which nothing may ever "repair". So for a backup, **everybody who writes has to pause**:

```mermaid
sequenceDiagram
    participant V as Visitors
    participant W as web
    participant S as Gateway and six services
    participant P as PostgreSQL
    Note over W: paused. New requests wait, none is lost
    V-->>W: request waits
    S->>P: finishes payments, refunds and events, at most 10 s
    Note over S: paused, with recovery, outbox, consumers,<br/>cleanup and reconciliation in them
    P->>P: pg_dump of six databases
    Note over S: continues
    Note over W: continues
    W->>S: the request that waited
```

A paused container keeps its memory and connections, so nothing starts again and no session ends. Docker calls it
"unhealthy" until its next check, so `create` ends when everything is healthy again. If a payment is still
unfinished after ten seconds, the backup contains it as unfinished. That is a state from which recovery knows
the way, and `backup.json` says how many there are.

`pg_dumpall`, a physical copy and continuous archiving (WAL) were considered too, see
[ADR 044](../adr/044-backups-while-writers-pause.md).

## What a backup contains

```text
20270101T030000Z-nightly/     only its owner can open it
├── backup.json               time, release, version and rows of each database, sums of the ledger
├── account_db.dump ... six files
├── SHA256SUMS
└── tested.json               only after a successful test
```

**Not in it:** Redis, Kafka, settings and secrets.

- **Redis** has only sessions and quotas. After a restoration, everybody starts again.
- **Kafka** has copies of events. Each event is also in the outbox of its service, in the database. The restoration marks
  those of the last 24 hours before the backup as unsent. Consumers
  [remember what they have processed](../adr/012-idempotent-event-consumption.md), so a repetition has no second effect.
- **Settings and secrets** need a safe place of their own. Without `secrets/`, the data can still be restored, because
  a new deployment creates new passwords.

An unfinished backup is called `.partial` and is removed if the program fails. `create` refuses to start if less than
`BACKUP_RESERVE_MB` would remain on the disk.

## Every day

A backup by hand is soon forgotten. On a Linux server, `crontab -e` of the user who owns the deployment:

```text
DEPLOY_HOME=/srv/payengine
15 3 * * * "$DEPLOY_HOME/releases/$(cat "$DEPLOY_HOME/releases/current")/files/scripts/backup.sh" create nightly
45 3 * * 0 cd "$DEPLOY_HOME/releases/$(cat "$DEPLOY_HOME/releases/current")/files" && ./scripts/backup.sh test "$(./scripts/backup.sh list | tail -n 1 | cut -d ' ' -f 1)"
```

Nothing installs this. The alerts [BackupMissing and BackupFailed](../observability/troubleshooting.md#backupmissing)
notice if it stops. A new release also creates a backup [before it changes a table](deployment.md#what-happens).

**Only a test shows that a backup works.** `test` starts PostgreSQL without a network, restores everything, compares the
rows of every table with `backup.json`, and applies the same rules for the money as
[after the load tests](../performance/financial-verification.md).

## Deleting old backups

Nothing deletes a backup automatically. `prune` lists those of this deployment that are older than the newest
`BACKUP_KEEP` (14). Only `prune --yes` deletes them. It always keeps the newest one that passed a test, and every folder
with files that it does not know.

## Restoring

A restoration **never** overwrites anything. It needs a deployment without a database:

```bash
export DEPLOY_HOME=/srv/payengine-new
/srv/bundle/files/scripts/release.sh prepare payengine-1.2.0.tar.gz
cd $DEPLOY_HOME/releases/1.2.0/files
./scripts/deploy-local.sh init             # then change settings.env, see below
./scripts/release.sh prepare ~/payengine-1.2.0.tar.gz
./scripts/backup.sh restore /backups/20270101T030000Z-nightly
./scripts/release.sh deploy 1.2.0
```

The new deployment needs another `DEPLOY_PROJECT`, and other ports and networks if the old one still exists. Use the
release from `backup.json`, or a newer one.

It refuses, before it changes anything, if

- the deployment already has a database, or its application is running,
- a file is missing, was changed, or the format is unknown,
- the tables are newer than the release, which could not read them,
- there is too little space.

Each database is restored completely or not at all. If the program is interrupted, the deployment does not start until
the same restoration was repeated. It continues with the database where it ended.

## If the worst happens

| What is lost                              | What to do                                                                          | What is missing afterwards |
| ----------------------------------------- | ----------------------------------------------------------------------------------- | -------------------------- |
| A container, or the computer was restarted | Nothing. Docker starts everything, and unfinished payments continue                 | Nothing                    |
| A release does not work                   | Nothing, or [Rollback](rollback.md)                                                 | Nothing                    |
| Redis                                     | Nothing                                                                             | Sessions. Everybody starts again |
| The volume of Kafka                       | `start` creates the topics. Consumers begin anew                                    | Events that were sent and not yet read. Send them again from the outbox, as a restoration does |
| The volume of PostgreSQL, or a table was damaged | [Restore](#restoring) into a new deployment, compare, and then change the address | Everything since the last backup |
| The whole server                          | A new server, the bundle, settings and secrets, and the newest backup **from another place** | Everything since that backup |

The last line needs a copy of the backups elsewhere, **which PayEngine does not create.**

### How much may be lost, and how long it may take

| Goal                                        | Proposal  | Why                                                                          |
| ------------------------------------------- | --------- | ---------------------------------------------------------------------------- |
| Lost work, at most (RPO)                    | 24 hours  | One backup each day. Demo workspaces live for two hours, so this is generous |
| Until it works again, same server (RTO)     | 1 hour    | Somebody has to notice, decide and check                                     |
| Until it works again, new server (RTO)      | 4 hours   | Also a server, a name, a certificate and the secrets                         |

**These are goals, and not measurements.** The programs themselves need [minutes](testing.md#releases-and-backups), with
little data and on the computers of GitHub. Nobody has restored PayEngine on another server yet.

With real money, a day of loss would be unacceptable. That would need continuous archiving or a second PostgreSQL server.

## Backups in another place

Recommended for the public server, and not implemented:

1. Encrypt on the server, before anything leaves it, for example with `age` and a public key. The private key is kept
   somewhere else, so a stolen server cannot read old backups.
2. Copy to a private bucket (Amazon S3) with a role that may only add objects, and neither read nor delete them.
3. Versions and Object Lock protect against deletion, and a lifecycle rule ends old copies.
4. Once a month, restore one of these copies, and not the local one.
