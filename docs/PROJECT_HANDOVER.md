# Project handover

State of **January 2, 2027**. This page says what exists, how it is operated, and what is still open. The details are in the
linked documents.

| Subject        | State                                                                                                 |
| -------------- | ----------------------------------------------------------------------------------------------------- |
| Live demo      | <https://payengine.srikanthbellamkonda.com>                                                            |
| Release        | `1.0.0-rc.1`, tag `v1.0.0-rc.1`, commit `a78e498`. A release candidate                                |
| Hosting        | One AWS EC2 server with Docker, behind a Cloudflare Tunnel                                            |
| Images         | Eleven, public in GitHub Container Registry, each for x86 and ARM                                     |
| Money          | Virtual only. No bank, card network or payment provider is connected                                  |
| Phases         | All complete                                                                                          |
| Security       | Automatic scans and an own assessment. **No independent review**                                      |

Names of the server, its account and the tunnel, and all credentials, are deliberately not in this public repository. Its
owner has to keep them in a safe place.

**Checked from outside on January 2, 2027:** the page is the one of this release, the API refuses requests without a session,
and metrics, API documentation and hidden files answer 404. The server itself was not examined for this document. The
[checklist](#check-on-the-server) names what has to be confirmed there.

## Completed phases

| Phase | Result                                              | Start reading                                             |
| ----- | --------------------------------------------------- | --------------------------------------------------------- |
| 1     | Project architecture and scaffolding                | [System overview](architecture/system-overview.md)        |
| 2     | PostgreSQL and account service                      | [Account service](api/account-service.md)                 |
| 3     | Double-entry ledger service                         | [Double-entry accounting](architecture/double-entry-accounting.md) |
| 4     | Payment service and idempotency                     | [Payment orchestration](architecture/payment-orchestration.md) |
| 5     | Kafka, transactional outbox and notifications       | [Event-driven architecture](architecture/event-driven-architecture.md) |
| 6     | Fraud detection engine                              | [Fraud detection engine](architecture/fraud-detection-engine.md) |
| 7     | Failure recovery and reconciliation                 | [Financial reconciliation](architecture/financial-reconciliation.md) |
| 8     | API gateway, Redis and rate limiting                | [API gateway](architecture/api-gateway.md)                |
| 9     | React dashboard and isolated interactive demo       | [Demo workspaces](architecture/demo-workspaces.md)        |
| 10    | Simulation Lab with diagrams and visual replay      | [Simulation Lab](architecture/simulation-lab.md)          |
| 11    | Monitoring, tracing and performance testing         | [Observability](observability/overview.md)                |
| 12A   | The whole application in containers                 | [Containers](deployment/overview.md)                      |
| 12B   | CI/CD, releases, backups, hardening, corrected images | [CI/CD](cicd/overview.md)                               |
| 12C   | Published images, public server and this handover   | [Server architecture](deployment/server-architecture.md)  |

## Start and stop locally

**In containers.** Needs only Docker. [Quick start](deployment/quick-start.md)

```bash
./scripts/deploy-local.sh init      # only the first time
./scripts/deploy-local.sh build
./scripts/deploy-local.sh start     # https://localhost:8443
./scripts/deploy-local.sh status
./scripts/deploy-local.sh verify    # 43 checks, changes nothing
```

```bash
./scripts/deploy-local.sh monitoring stop    # if the monitoring runs
./scripts/deploy-local.sh stop               # keeps all data
```

**For development.** Each service runs as a Java process. [Development guide](development.md)

```bash
./scripts/init-env.sh
./scripts/provision-databases.sh && ./scripts/provision-kafka.sh && docker compose up -d --wait redis
```

Then start the services and the frontend. To stop, end them with `Ctrl+C`, and then:

```bash
docker compose stop                 # keeps all data
```

Never use `docker compose down -v`, `docker volume prune` or `docker system prune --volumes`. They delete the ledger.

## Release and deployment

```mermaid
flowchart LR
    M["Commit on main<br/>CI, Security, Containers passed"] --> T["Tag v1.2.0"]
    T --> B["Release workflow<br/>build, scan"]
    B --> P["Publish<br/>images, signed bundle,<br/>draft release"]
    P --> S["On the server<br/>validate, prepare, deploy"]
    S --> V["Checks and smoke test"]
    V -->|"fails"| R["Earlier release runs again"]
```

1. Merge the change, and wait until CI, Security and Containers have passed for the commit on `main`.
2. If there is a new migration, examine [`database-compatibility.json`](../infrastructure/release/database-compatibility.json).
3. Set and push the tag. A published version can never be replaced, so a correction gets a new number:

   ```bash
   git tag v1.0.0 && git push origin v1.0.0
   ```

4. The workflow [Release](cicd/release-management.md) builds, scans and publishes the images and creates a **draft** release with the
   bundle. Publishing needs the repository variable `RELEASE_PUBLISHING`.
5. Check the [origin of the bundle](cicd/release-management.md#proof-of-origin), and copy it to the server.
6. On the server, with `DEPLOY_HOME` set to the folder of the deployment:

   ```bash
   ./scripts/release.sh validate payengine-1.0.0.tar.gz
   ./scripts/release.sh prepare payengine-1.0.0.tar.gz
   ./scripts/release.sh deploy 1.0.0 --dry-run
   ./scripts/release.sh deploy 1.0.0       # about a minute without the application
   ```

**Going back:** `./scripts/release.sh rollback --dry-run`, then without `--dry-run`. It replaces programs and never the
databases. See [Rollback](deployment/rollback.md).

**Deploying is manual.** The workflow *Deploy* checks a release but is not connected to the server, and has never run.

### Settings behind Cloudflare Tunnel

| Setting         | Value                                        | Otherwise                                                        |
| --------------- | -------------------------------------------- | ---------------------------------------------------------------- |
| `PUBLIC_ORIGIN` | `https://payengine.srikanthbellamkonda.com`  | The gateway refuses each launch and payment with 403             |
| `WEB_ADDRESS`   | `127.0.0.1`                                  | `check` refuses the start                                        |
| `FRONT_PROXY`   | `host`, if `cloudflared` runs on the server itself and connects to `127.0.0.1` | All visitors share one address, and so **one quota**: five launches in an hour for everybody together |

[Addresses of visitors](deployment/reverse-proxy.md#addresses-of-visitors) explains the last one.

## Backup and recovery

```bash
./scripts/backup.sh create            # one moment of all six databases
./scripts/backup.sh list
./scripts/backup.sh test NAME     # restores it into a temporary database and checks the money
./scripts/backup.sh restore NAME  # only into a new deployment, never over an existing one
```

- Nothing creates backups by itself. The [lines for `cron`](deployment/backup-and-restore.md#every-day) have to be
  installed on the server.
- Backups stay on the same disk. A copy in another place is not implemented.
- A backup contains the databases only. Keep `settings.env`, `secrets/` and `tls/` in a safe place of their own.
- After the loss of a server: a new server, the bundle, settings, secrets, and the newest backup from another place.

Visitors lose nothing of value if the demo data is lost, because it is deleted after a few hours anyway.
[Backup, restoration and disasters](deployment/backup-and-restore.md) describes each case.

## Monitoring and troubleshooting

```bash
./scripts/release.sh status                      # the version that runs
./scripts/deploy-local.sh status                 # containers and addresses
./scripts/deploy-local.sh logs payment-service
./scripts/deploy-local.sh stats                  # memory and processor
./scripts/deploy-local.sh start monitoring       # Prometheus, Alertmanager and Grafana
```

Run them in the folder of the release on a server, with `DEPLOY_HOME` set. The monitoring listens on `127.0.0.1` only. Use a
tunnel for administration, and never publish it. Prefer basic monitoring to `start full`, because Tempo has an
[open vulnerability](cicd/remaining-findings.md).

| What happens                                | Look at                                                                                   |
| ------------------------------------------- | ----------------------------------------------------------------------------------------- |
| The address does not answer at all, or Cloudflare shows an error | The server, then the service `cloudflared` on it, then `status`      |
| The page opens, but every change gets 403   | `PUBLIC_ORIGIN`                                                                           |
| "Too many demos" for everybody              | `FRONT_PROXY`, and [the limits](architecture/demo-workspaces.md#operation)                |
| 502 or 504 with `outcome: UNKNOWN`          | The payment may exist. Repeat it only with the same key                                   |
| A container restarts again and again        | Its logs, then `stats`. `Exited (137)` is usually a lack of memory                        |
| An alert                                    | Its [runbook](observability/troubleshooting.md)                                           |
| Anything else                               | [Troubleshooting the containers](deployment/troubleshooting.md)                           |

[Maintenance](deployment/maintenance.md) lists what to do once a month.

## Check on the server

These points cannot be seen from outside or from this repository:

- [ ] `FRONT_PROXY` fits to the tunnel, so that each visitor has a quota of their own.
- [ ] `release.sh status` and `deploy-local.sh verify` succeed.
- [ ] The security group lets nothing in that is not needed.
- [ ] A daily backup is installed, and one was tested.
- [ ] Settings, secrets and the newest backup exist in another place.
- [ ] Monitoring runs, and an alert reaches a person.
- [ ] A budget alarm for AWS exists, and the system installs security updates.

In Cloudflare:

- [ ] *Always Use HTTPS* is on. On January 2, 2027, `http://` was answered without a redirect. The session cookie needs
  HTTPS, so a visitor who types that address cannot launch a demo.
- [ ] *Web Analytics* does not insert its script. The security policy of the page blocks it, which only leaves an error in the
  console of the browser.

## Known limitations

- **One server, and one of each part.** If it fails, the demo is gone until somebody repairs it. A deployment interrupts it for
  about a minute.
- **Nobody independent has examined the security.** There are [known findings](cicd/remaining-findings.md) in the optional
  monitoring, with a review due on February 1, 2027.
- **Visitors are anonymous.** There are no user accounts, and operator functions are off in every deployment. A payment held for
  review stays held.
- **Few visitors at the same time,** five by default on a server. Somebody with many addresses can occupy all places.
- US dollars and full refunds only.
- Traffic between the containers is not encrypted, and secrets are [files without encryption](deployment/configuration.md#limits).
- No measurement of the public server is recorded. All [performance figures](performance/benchmark-results.md) come from a laptop.

## Open in the repository

- Three pull requests of Dependabot (#2, #3 and #4). The one for Java (#2) fails in CI, because the Kafka image has to
  get the [same versions](adr/046-corrected-images-of-others.md) in the same change. Handle them
  [one at a time](cicd/security-scanning.md#updates).
- The draft of the release on GitHub is not published.
- The repository has no license. Without one, others may read the code but have no right to use it.
- The workflow *Deploy* still contains comments and a message from the time without a server.
- Branch protection and the dependency graph are off. Both are settings of the repository.

## Possible next steps

1. Encrypted backups in another place, and a restoration from there.
2. Alerts that reach a person, and a check of the address from outside.
3. Release `1.0.0` after some time without problems, with the pending updates.
4. Deployment from GitHub with [OIDC and Systems Manager](cicd/release-management.md#deployment-from-github), without a stored key.
5. A measurement on the server, and limits that fit to it.
6. User accounts with roles, which would allow operator functions for a protected group.
7. Partial refunds and more currencies. Both need [further design of the ledger](adr/004-double-entry-accounting.md).
8. Managed PostgreSQL and a second instance of each service, if availability ever matters.
