# PayEngine on a server

How a release runs on one Linux server, for example an EC2 instance. The programs described here are
[tested](testing.md#releases-and-backups) on computers of GitHub and on a laptop.

## The public demo

Release `1.0.0-rc.1` runs on one AWS EC2 server with Docker at <https://payengine.srikanthbellamkonda.com>. Its images come from
GitHub Container Registry. Visitors reach it through a Cloudflare Tunnel:

```mermaid
flowchart LR
    V["Visitor"] -->|"HTTPS"| CF["Cloudflare<br/>name and certificate"]
    subgraph SRV["AWS EC2"]
        CD["cloudflared"] -->|"127.0.0.1"| WEB["web"] --> APP["gateway and services"]
    end
    CD -->|"opens the tunnel"| CF
```

`cloudflared` connects to Cloudflare from the inside, so the server needs no open port for the web. The tunnel takes the place of
the "other proxy" below, and [two settings](../PROJECT_HANDOVER.md#settings-behind-cloudflare-tunnel) have to fit to it. Its own
configuration is not part of this repository.

## The general picture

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

Two ways are possible. The public demo uses the first one, with Cloudflare Tunnel as the proxy:

1. **Another proxy on the same server** receives all visitors and passes them on. Cloudflare has the certificate for the
   tunnel. Caddy would be another example, which gets and renews certificates by itself. The proxy passes requests to
   `https://127.0.0.1:8443` with the original name in `Host`. With `FRONT_PROXY=host`, Nginx takes the address of a visitor from `X-Forwarded-For` of that proxy.
   It believes only connections from this computer and only the last address in the header, so the proxy has to write the
   address that it sees itself at the end. Cloudflare does so, and Caddy replaces the whole header.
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
