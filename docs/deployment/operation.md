# Operation

## Start

`./scripts/deploy-local.sh start` checks the settings and waits until every container is healthy. The order protects a
small processor from seven Java programs that start at once:

```mermaid
flowchart LR
    A["postgres, kafka, redis"] --> B["postgres-init<br/>kafka-init"]
    B --> C["account, ledger, fraud"]
    C --> D["payment, notification"]
    D --> E["reconciliation"]
    D --> F["api-gateway"]
    F --> G["web"]
```

No service depends on this order. If another one is missing, it tries again. Nginx is last, so a visitor comes only when
everything can answer.

- `postgres-init` creates missing databases and logins, and `kafka-init` missing topics. Neither deletes anything.
- Each service brings its own tables up to date with Flyway before it accepts requests. Migrations that were already
  applied are skipped. If one fails, the service does not start and the old data stays as it was.

After a restart of the computer, Docker starts the containers again by itself (`unless-stopped`), unless they were
stopped with `stop`.

## Stop

`./scripts/deploy-local.sh stop` **keeps all data**. Each service gets a signal, accepts no new requests and has 45
seconds to finish the others. PostgreSQL and Kafka have 60 seconds to write everything to the disk.

What is still unfinished then continues after the next start: payments from the
[database](../architecture/payment-recovery.md), events from the [outbox](../architecture/transactional-outbox.md).

## Health checks

| Container        | Check, every 10 to 15 seconds                            | What it means                                  |
| ---------------- | -------------------------------------------------------- | ---------------------------------------------- |
| Services, gateway | `/actuator/health/readiness`                            | It accepts requests                            |
| `web`            | `/healthz`                                               | Nginx answers                                  |
| `postgres`       | `pg_isready` over the network                            | It accepts connections, not only its own preparation |
| `kafka`          | Its port                                                 | The broker has finished its start. Kafka's own tools would start a Java program each time |
| `redis`          | `PING` with the login of the gateway                     | It answers, and the password is right          |

Docker restarts a container whose program has **ended**. It does not restart one that is only unhealthy; `status` and
[the alerts](monitoring.md) show those.

## Storage

| Volume                             | Content                                                    | If it is lost                                           |
| ---------------------------------- | ---------------------------------------------------------- | ------------------------------------------------------- |
| `payengine-deploy_postgres-data`   | All six databases                                          | Everything is lost                                      |
| `payengine-deploy_kafka-data`      | Events of the last 7 days, and who has read how far        | Events that were sent but not yet read                  |
| `payengine-deploy_logs`            | Log files, only with [full monitoring](monitoring.md)      | Nothing that matters                                    |
| `payengine-deploy-monitoring_...`  | Metrics, dashboards' state, alerts                         | History of the measurements                             |

Redis stores nothing on a disk, see [ADR 029](../adr/029-anonymous-visitor-sessions.md). Containers keep at most 30 MB of their output each.

The volumes stay when containers are stopped, replaced or removed. Only `./scripts/deploy-delete.sh` deletes them.

**The demo removes its own records.** A demo workspace ends after at most two hours, or 30 minutes without activity,
and is deleted one hour later. This also happens right after a start, if its time was over in the meantime.

## Backup

`./scripts/backup.sh create` saves all six databases at one moment, and `test` proves that the result can be used. See
[Backup, restoration and disasters](backup-and-restore.md). The folder `.deploy/` with settings and secrets needs a backup as
well.

## Update

```bash
git pull
./scripts/deploy-local.sh build
./scripts/backup.sh create
cp -p .deploy/settings.env .deploy/settings.env.before
./scripts/deploy-local.sh stop
./scripts/deploy-local.sh init     # adds settings that are new
./scripts/deploy-local.sh start
```

Without `stop`, Docker replaces PostgreSQL and Kafka while the services still use them. Nothing is lost, but it takes longer.

Flyway only goes forward. This way has no return to an older version. [Releases](deployment.md) have one: they check
everything first, create a backup before a migration, and return by themselves if the new version fails.

Give a version a name with `PAYENGINE_VERSION`, for example the commit. Otherwise `local` is overwritten by each build.
