# Configuration

`init` creates a folder that Git ignores:

```text
.deploy/                       only its owner can open it
├── settings.env               from .env.deploy.example, nothing private
├── secrets/                   one file for each password or token
└── tls/certificate.pem, key.pem
```

`DEPLOY_HOME` chooses another folder, and so another deployment. It needs its own project name, ports and `EDGE_SUBNET`.

## Settings

All of them are in [`.env.deploy.example`](../../.env.deploy.example). After a change, `start` replaces the containers
that are affected.

| Setting                                            | Default             | Meaning                                              |
| -------------------------------------------------- | ------------------- | ---------------------------------------------------- |
| `DEPLOY_PROJECT`                                   | `payengine-deploy`  | Start of the names of containers, networks, volumes  |
| `WEB_ADDRESS`                                      | `127.0.0.1`         | No other value is accepted. A tunnel or another proxy reaches it from the same server |
| `WEB_PORT`, `PUBLIC_ORIGIN`                        | `8443`, `https://localhost:8443` | The address in the browser. Change both together |
| `EDGE_SUBNET`                                      | `172.31.83.0/28`    | [Network](networking.md#names) of Nginx and the gateway |
| `PAYENGINE_VERSION`                                | `local`             | Tag of the images                                    |
| `SERVICE_MEMORY`, `SERVICE_JAVA_OPTIONS`           | `448m`, `-Xmx180m ...` | [Memory](resources.md#limits) of each service     |
| `REDIS_MAX_MEMORY`, `POSTGRES_SHARED_BUFFERS`      | `32mb`, `128MB`     | Memory of Redis and PostgreSQL                       |
| `DB_POOL_SIZE`, `RECONCILIATION_DB_POOL_SIZE`, `POSTGRES_MAX_CONNECTIONS` | `10`, `5`, `80` | Database connections. Five times the first and the second, plus one for each service during its start, must fit into the third |
| `KAFKA_EVENT_RETENTION_MS`, `KAFKA_DEAD_LETTER_RETENTION_MS` | 7 and 30 days | How long events are kept                        |
| `MAX_CONCURRENT_REQUESTS`, `..._RESERVED`, `..._PER_VISITOR` | `64`, `16`, `24` | [Requests at the same time](resource-protection.md) |
| `BACKUP_FOLDER`, `BACKUP_KEEP`, `BACKUP_RESERVE_MB` | `backups`, `14`, `1024` | [Backups](backup-and-restore.md): where, how many `prune` keeps, and how much space must remain |
| `DISK_WARNING_PERCENT`, `DISK_CRITICAL_PERCENT`    | `15`, `5`           | [Alerts](../observability/alerting.md) about free space |
| `ALERT_DELIVERY`                                   | `local`             | `webhook` also [sends alerts](../observability/alerting.md#sending-alerts-somewhere) to the address in the file `alert-webhook-url` |
| `RELEASE_REGISTRY`                                 | GitHub's registry   | The only place where images of a [release](deployment.md) may come from |
| `FRONT_PROXY`, `PUBLIC_SUBNET`                     | `none`, `172.31.83.16/28` | [Another proxy](server-architecture.md#name-and-certificate) in front. Only for releases |
| `DEMO_...`, `SIMULATION_MAX_RUNNING`               | See file            | [Limits for visitors](../architecture/demo-workspaces.md) |
| `LOG_FORMAT`                                       | `ecs`               | JSON logs. Empty for readable lines                  |
| `GRAFANA_USER`, `GRAFANA_PORT`, `PROMETHEUS_PORT`, `ALERTMANAGER_PORT`, `TRACING_SAMPLING_PROBABILITY` | See file | [Monitoring](monitoring.md) |

**Variables of the shell have no effect.** The script gives Docker only these settings. So a forgotten `export` from
development cannot change a deployment.

## What is not a setting

These values are fixed in [`docker-compose.deploy.yml`](../../docker-compose.deploy.yml). `check` refuses them in
`settings.env`.

| Value                                     | Effect                                                       |
| ----------------------------------------- | ------------------------------------------------------------ |
| `LOCAL_DEVELOPMENT_ACCESS: "false"`       | Nobody gets into the development workspace                   |
| `OPERATOR_MODE_ENABLED: "false"`          | Operator functions do not exist                              |
| `SESSION_COOKIE_SECURE: "true"`           | The cookie is only sent with HTTPS                           |
| `SPRINGDOC_..._ENABLED: "false"`          | No API documentation                                         |
| `GATEWAY_TRUSTED_PROXIES`                 | Always the network `edge`                                    |

The services have a second protection: with one of the first two relaxed and an address that others can reach, the
gateway [does not start](../architecture/security.md#development-and-deployment).

## Secrets

| Files                                             | Who gets them                                                    |
| ------------------------------------------------- | ---------------------------------------------------------------- |
| `POSTGRES_ADMIN_PASSWORD`                         | `postgres`, `postgres-init`                                      |
| `<SERVICE>_DB_PASSWORD`, `<SERVICE>_DB_OWNER_PASSWORD` | This service, `postgres-init`                               |
| `<SERVICE>_SERVICE_SECRET`, `API_GATEWAY_SERVICE_SECRET` | This service, and the services that it calls              |
| `REDIS_PASSWORD`                                  | `redis`, `api-gateway`                                           |
| `METRICS_TOKEN`                                   | The gateway, all services, `prometheus`                          |
| `GRAFANA_PASSWORD`                                | `grafana`                                                        |
| `tls/key.pem`                                     | `web`                                                            |

`init` writes 24 random bytes from `openssl` into each file, as 48 characters. It never prints, changes or replaces an
existing one. In a container, a secret is a file in `/run/secrets`. It is no variable, no argument of a build and no part of an image.

`check` refuses a secret that is missing, shorter than 32 characters, made of fewer than 8 different characters, equal
to another one, or contained in the `.env` of the development environment.

### Replacing a secret

Most of them can be replaced while the deployment is stopped: delete the file, then run `init` and `start`.

| Secret                                | Also necessary                                                                    |
| ------------------------------------- | --------------------------------------------------------------------------------- |
| `<SERVICE>_DB_...PASSWORD`            | Nothing. `postgres-init` gives each login the password of the file at every start |
| `POSTGRES_ADMIN_PASSWORD`             | First change it in the running database: `ALTER ROLE postgres PASSWORD '...'`     |
| `GRAFANA_PASSWORD`                    | Change it in Grafana, which reads the file only for its first start               |
| Certificate                           | Delete both files in `tls/`                                                       |

### Limits

- **The files are not encrypted.** The folder keeps other users of this computer out, but not its administrator, and not
  somebody with a copy of the disk. The files themselves are readable for everybody who gets past the folder, because
  the programs in the containers have other user numbers.
- **Whoever can use Docker can read all secrets,** because this is equal to administrator rights.
- Secrets are [replaced by hand](maintenance.md#replacing-secrets), and nothing reminds you.
- A cloud's own secret store is not connected.

## Files that must stay private

[`.gitignore`](../../.gitignore) keeps `.deploy/` and all `.env` files out of Git, and
[`.dockerignore`](../../.dockerignore) keeps everything out of a build that is not listed. A test puts 24 kinds of private
files into a folder, from a `.env` file and a key to a database backup, and proves that none arrives in an image.
