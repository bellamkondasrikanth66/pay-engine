# PayEngine in containers

The whole of PayEngine runs in containers on one computer: the page, the gateway, the six services, PostgreSQL, Kafka
and Redis. One script creates the settings, builds the images and starts everything.

**A local start is not a public deployment.** It listens on `127.0.0.1` only and has a certificate that no browser knows. The
[public demo](server-architecture.md#the-public-demo) runs the same containers from a published release. All money is virtual.

| Page                                       | Content                                                        |
| ------------------------------------------ | -------------------------------------------------------------- |
| [Quick start](quick-start.md)              | From a clone to the running application                         |
| [Operation](operation.md)                  | Start, stop, health checks and storage                         |
| [Server architecture](server-architecture.md) | How a release runs on a server, and the public demo         |
| [Deployment](deployment.md)                | Deploying a release, step by step                              |
| [Rollback](rollback.md)                    | Returning to an older release, and when that is refused        |
| [Backup and restoration](backup-and-restore.md) | Saving all databases, restoring them, and disasters       |
| [Maintenance](maintenance.md)              | What grows, and what to do about it                            |
| [Resource protection](resource-protection.md) | Limits for visitors and floods of requests                  |
| [Hardening](security-hardening.md)         | What was examined, and which threats remain                    |
| [Server at AWS](aws-readiness.md)          | The recommendation from before the deployment, and its state   |
| [Configuration](configuration.md)          | All settings, and where the secrets are                        |
| [Networks](networking.md)                  | Which container reaches which                                  |
| [Reverse proxy](reverse-proxy.md)          | HTTPS, paths, headers and errors at the entrance               |
| [Images](images.md)                        | How the images are built, and for which processors             |
| [Monitoring](monitoring.md)                | Prometheus, Grafana and alerts for the containers              |
| [Resources](resources.md)                  | What was measured, and what it says about a server             |
| [Testing](testing.md)                      | How all of this is tested, and the results                     |
| [Troubleshooting](troubleshooting.md)      | If something does not work                                     |

Decisions: [images](../adr/038-container-images.md), [entrance and networks](../adr/039-single-entrance-and-private-networks.md),
[secrets](../adr/040-secrets-as-files.md).

![The overview of a demo workspace, delivered by the containers](images/dashboard-in-containers.png)

## Architecture

```mermaid
flowchart TB
    B["Browser"] -->|"HTTPS, 127.0.0.1:8443"| WEB["web<br/>Nginx and the page"]
    WEB -->|"/api/"| GW["api-gateway"]
    GW --> RED[("redis")]
    GW --> SVC

    subgraph SVC["Services"]
        direction LR
        ACC["account-service"]
        PAY["payment-service"]
        LED["ledger-service"]
        FRA["fraud-service"]
        NOT["notification-service"]
        REC["reconciliation-service"]
    end

    SVC --> PG[("postgres<br/>six databases")]
    SVC <-.->|"events"| K[["kafka"]]
    PGI["postgres-init"] -.->|"once at each start"| PG
    KI["kafka-init"] -.->|"once at each start"| K
```

| Container                | Image                       | Task                                                          | Keeps data |
| ------------------------ | --------------------------- | ------------------------------------------------------------- | ---------- |
| `web`                    | `payengine/web`             | HTTPS, the page, passes `/api/` to the gateway                | No         |
| `api-gateway`            | `payengine/api-gateway`     | Sessions, quotas, list of approved requests                   | No         |
| `account-service`        | `payengine/account-service` | Customers, accounts, demo workspaces, simulations             | In PostgreSQL |
| `payment-service`        | `payengine/payment-service` | Payments and refunds                                          | In PostgreSQL |
| `ledger-service`         | `payengine/ledger-service`  | Balances and entries                                          | In PostgreSQL |
| `fraud-service`          | `payengine/fraud-service`   | Risk of a payment                                             | In PostgreSQL |
| `notification-service`   | `payengine/notification-service` | Simulated notifications                                  | In PostgreSQL |
| `reconciliation-service` | `payengine/reconciliation-service` | Compares payments and ledger                           | In PostgreSQL |
| `postgres`               | `payengine/postgres`, 18.7  | One database for each service                                 | Volume     |
| `kafka`                  | `payengine/kafka`, 4.4.0    | Events, one broker without ZooKeeper                          | Volume     |
| `redis`                  | `payengine/redis`, 8.2.13   | Sessions and quotas                                           | [No, on purpose](../adr/029-anonymous-visitor-sessions.md) |
| `postgres-init`, `kafka-init` | As above               | Create missing databases, logins and topics, then end         | No         |

The last three are the official images [with corrections](../adr/046-corrected-images-of-others.md).

## Containers or development?

Both ways stay. They share no database, volume, network, port or secret, and can even run at the same time if there is
enough memory.

|                    | [Development](../development.md)       | Containers                                     |
| ------------------ | ---------------------------------------------------- | ---------------------------------------------- |
| For                | Changing the code                                    | Using the application as it would be delivered |
| Services           | Java processes, started one by one or from an editor | Containers                                     |
| Page               | Vite, `http://localhost:5173`                        | Nginx, `https://localhost:8443`                |
| Settings           | `.env`                                               | `.deploy/settings.env` and `.deploy/secrets/`  |
| Compose project    | `payengine`                                          | `payengine-deploy`                             |
| Development workspace | Available on request                              | Does not exist for anybody                     |
| API documentation  | Swagger UI                                           | Switched off                                   |
| Ports              | Each service, PostgreSQL, Kafka and Redis            | Only `8443`                                    |

## Known limitations

- **One of each.** If the computer or a container fails, that part is missing until it is back. Payments recover by
  themselves, but nobody takes over in the meantime.
- Redis forgets all sessions when it restarts. Visitors then start a new demo.
- Backups stay on the same computer, and alerts stay in a log unless a webhook is set.
- Traffic between the containers is not encrypted, and [secrets are plain files](configuration.md#limits).
- Operator functions are off. A payment that is held for review stays held in this installation.
- The files are written for one computer. Several servers need another tool, such as Kubernetes or ECS.

## On a server

The containers run on a Linux server as they are. A server does not build images: it gets a
[published release](deployment.md) from GitHub's registry. What was needed for that, and what is still open:

| Subject                                   | State                                                                                    |
| ----------------------------------------- | ---------------------------------------------------------------------------------------- |
| Name and certificate that browsers know   | Cloudflare has both                                                                      |
| Way to the server                         | A Cloudflare Tunnel from the inside. `check` still refuses every address except `127.0.0.1` |
| Published images                          | [In GitHub's registry](../cicd/container-images.md#registry) since `1.0.0-rc.1`          |
| Protection against floods                 | Cloudflare in front, and [limits for everybody](resource-protection.md)                  |
| Firewall, updates, access                 | Settings of the server. See the [checklist](../PROJECT_HANDOVER.md#check-on-the-server)   |
| Secrets from a safe place                 | Open. They are [files](configuration.md#limits)                                          |
| Backups in another place                  | Open. They [exist](backup-and-restore.md), but only on the same disk                     |
| Alerts that reach a person                | Open. They [can be sent](../observability/alerting.md#sending-alerts-somewhere)          |
| A measurement on that server              | Open. [Resources](resources.md) come from a laptop                                       |
| A security review by somebody else        | Open                                                                                     |

[Security architecture](../architecture/security.md#public-deployment) has the same subject from the view of the application.
