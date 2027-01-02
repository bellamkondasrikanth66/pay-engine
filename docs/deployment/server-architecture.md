# PayEngine on a server

How a release would run on one Linux server, for example an EC2 instance. **No such server exists.** What is described
here was tried on computers of GitHub and on a laptop, always without a public address.

```mermaid
flowchart TB
    subgraph GH["GitHub"]
        ACT["Actions<br/>tests, builds, scans"] --> REG[("Registry<br/>eleven images")]
        ACT --> BUN["Bundle<br/>release.json and files"]
    end
    V["Visitors"] -->|"HTTPS"| FP
    subgraph SRV["Linux server with 8 GB"]
        FP["Another proxy, optional<br/>certificate for a real name"] -->|"127.0.0.1:8443"| WEB
        subgraph PE["Compose project payengine"]
            WEB["web"] --> GW["api-gateway"] --> SVC["six services"]
            SVC --> PG[("postgres")]
            SVC --> KA[["kafka"]]
            GW --> RE[("redis")]
        end
        MON["Monitoring, optional<br/>only on 127.0.0.1"] -.-> PE
        BAK["backups/"]
    end
    REG -->|"by digest"| PE
    BUN -->|"prepare, deploy"| PE
    PG -->|"every night"| BAK
```

**The server builds nothing.** It has Docker, Python 3 and the bundle, but no source code, Java, Node.js or Maven.

## What is different from a local start

[`docker-compose.server.yml`](../../docker-compose.server.yml) is added to the same
[`docker-compose.deploy.yml`](../../docker-compose.deploy.yml). Everything else, such as networks, secrets, limits
and health checks, is identical and tested once for both.

|                | `deploy-local.sh build`                    | `release.sh deploy`                                        |
| -------------- | ------------------------------------------ | ---------------------------------------------------------- |
| Images         | Built here, with the tag `local`           | From the registry, each one by its digest                  |
| Files          | From the repository                        | From the bundle, in `$DEPLOY_HOME/releases/<version>/files` |
| Visitors       | 10, and 5 simulations at the same time     | 5, and 2 simulations at the same time                      |
| Another proxy  | No                                         | Possible with `FRONT_PROXY=host`                           |

## Folders

```text
/srv/payengine/                DEPLOY_HOME, only its owner can open it
├── settings.env, secrets/, tls/
├── releases/
│   ├── current, previous      the version that runs, and the one before it
│   └── 1.2.0/                 release.json, images.env, files/
├── history.jsonl              who was deployed when, and how it ended
├── status/                    the newest backup, for Prometheus
└── backups/
```

## Name and certificate

Two ways are prepared. Both need a decision in the next phase:

1. **Another proxy on the same server** receives all visitors of several applications and has the certificates, for
   example Caddy, which gets and renews them by itself. It passes requests to `https://127.0.0.1:8443` with the original
   name in `Host`. With `FRONT_PROXY=host`, Nginx takes the address of a visitor from `X-Forwarded-For` of that proxy.
   It believes only connections from this computer; everybody else still cannot claim an address. The proxy has to
   replace this header and not extend one that a visitor sent. Caddy does so by default.
2. **PayEngine alone.** Nginx takes the certificate from `tls/`, and `start` begins to use a renewed one. This needs a
   public address, which `check` still refuses on purpose.

`PUBLIC_ORIGIN` is the address in the browser in both cases, for example `https://pay.example.com`.

## Monitoring

`deploy-local.sh start monitoring` also works for a release. Grafana, Prometheus and Alertmanager listen on `127.0.0.1`
of the server. An SSH tunnel makes them visible on your computer: `ssh -L 3001:127.0.0.1:3001 server`. Never publish
them.

## What one server means

If it fails, PayEngine is gone until somebody [restores it](backup-and-restore.md#if-the-worst-happens). Each
deployment interrupts it for about a minute. Two copies side by side would avoid that, but they need twice the memory and a
second way to divide events and recovery. For a portfolio, the minute is the better price.
