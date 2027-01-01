# Maintenance

What grows, what limits it, and what somebody has to do. **Nothing here deletes records, volumes, backups or images
automatically.**

| What                       | Limit                                                                     | By whom        |
| -------------------------- | ------------------------------------------------------------------------- | -------------- |
| Output of the containers   | 3 files of 10 MB each. About 330 MB for all eleven, or 500 MB with monitoring | Docker      |
| Log files of full monitoring | 30 MB for each service, 2 days                                          | The services   |
| Ended demo workspaces      | One hour after their end. At most `DEMO_MAX_STORED` exist                 | The services   |
| Events                     | `KAFKA_EVENT_RETENTION_MS`, 7 days                                        | Kafka          |
| Metrics                    | 48 hours and 512 MB                                                         | Prometheus     |
| Backups                    | None. `./scripts/backup.sh prune`                                         | **You**        |
| Images of older releases   | None. [Below](#images-of-older-releases)                                  | **You**        |
| Cache of builds            | Only where images are built. `docker builder prune`                       | **You**        |

The dashboard *JVM and Database* shows disk, databases, Kafka and backups. The
[alerts](../observability/alerting.md#two-levels) begin at 15 % of free space.

## Once a month

1. `./scripts/release.sh status` and `./scripts/deploy-local.sh verify`.
2. `./scripts/backup.sh list`. Has the newest one been tested?
3. `./scripts/backup.sh prune`, and with `--yes` if the list is right.
4. Images of older releases.
5. Updates of the operating system and of Docker. A restart needs about a minute.
6. Is there a newer release? It also brings corrected packages for the images.

## Images of older releases

Each release needs 1.5 to 2 GB, of which Java and Alpine are shared. Keep the running one, the previous one, and every
release whose version is in `backup.json` of a backup that you want to keep.

```bash
./scripts/release.sh status                       # "running" and "previous" stay
sed -n 's/^IMAGE_[A-Z_]*=//p' .deploy/releases/1.0.0/images.env | xargs docker image rm
```

Docker refuses to remove an image that a container uses. The description of the release in `releases/1.0.0/` is small
and stays. If its images are needed again, `prepare` downloads them.

## Never

- `docker volume prune`, `docker system prune --volumes` and `docker compose down --volumes`. The ledger is in a volume.
- Deleting files in a volume, or rows in a database. The ledger has triggers against it, and
  [corrections are new entries](../adr/004-double-entry-accounting.md).
- `deploy-delete.sh`, unless the deployment with all data should disappear. It asks for the name first.

## Replacing secrets

[Replacing a secret](configuration.md#replacing-a-secret) describes each one. A good moment is the next release, because
both need a short interruption. Create a backup, then:

```bash
./scripts/deploy-local.sh stop
# delete the files of the secrets that should be replaced, for example .deploy/secrets/LEDGER_SERVICE_SECRET
./scripts/deploy-local.sh init
./scripts/deploy-local.sh start
```

Once a year is enough without a reason. If somebody may have read one, replace all of them at once, including the
certificate. The session of every visitor ends, because Redis starts anew.
