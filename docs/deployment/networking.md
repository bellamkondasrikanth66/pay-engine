# Networks

A container reaches another one only if both are in the same network. [ADR 039](../adr/039-single-entrance-and-private-networks.md)
explains why there are six.

```mermaid
flowchart LR
    B["Browser on this computer"] -->|"127.0.0.1:8443"| WEB

    subgraph public["public"]
        WEB["web"]
    end
    subgraph edge["edge, internal"]
        WEB2["web"] -->|8080| GW["api-gateway"]
    end
    subgraph sessions["sessions, internal"]
        GW2["api-gateway"] -->|6379| R[("redis")]
    end
    subgraph services["services, internal"]
        GW3["api-gateway"] -->|"8081 to 8086"| S["six services"]
    end
    subgraph data["data, internal"]
        S2["six services"] -->|5432| P[("postgres")]
    end
    subgraph events["events, internal"]
        S3["five services"] <-->|19092| K[["kafka"]]
    end

    WEB ~~~ WEB2
    GW ~~~ GW2
    GW ~~~ GW3
    S ~~~ S2
    S ~~~ S3
```

| Network    | Who is in it                                        | Internet | Purpose                                 |
| ---------- | --------------------------------------------------- | -------- | --------------------------------------- |
| `public`   | `web`                                               | Yes      | The published port                      |
| `edge`     | `web`, `api-gateway`                                | No       | The way from the entrance to the gateway |
| `sessions` | `api-gateway`, `redis`                              | No       | Sessions and quotas                     |
| `services` | `api-gateway`, the six services; with monitoring also `prometheus` and `tempo` | No | Calls between services |
| `data`     | The six services, `postgres`, `postgres-init`       | No       | Databases                               |
| `events`   | All services except `account-service`, `kafka`, `kafka-init` | No | Events                                  |

"No" means Docker's `internal: true`: there is no way to the internet, and no port can be published.

## Ports

| Address                  | Container      | When                       |
| ------------------------ | -------------- | -------------------------- |
| `127.0.0.1:8443`         | `web`          | Always                     |
| `127.0.0.1:3001`         | `grafana`      | With monitoring            |
| `127.0.0.1:9091`         | `prometheus`   | With monitoring            |
| `127.0.0.1:9094`         | `alertmanager` | With monitoring            |

All of them can be changed in the [settings](configuration.md), but not the `127.0.0.1`. Other computers in the same
network cannot open the page.

## Names

Containers use names such as `payment-service:8082` and `postgres:5432`. Docker answers them, and only for containers of
a common network. No container has a fixed address. Nginx asks again after 10 seconds, so it finds a gateway that
was replaced.

`localhost` inside a container is the container itself. The only settings with it are health checks.

The `edge` network has a fixed range, `172.31.83.0/28`, because the gateway must know whose
[forwarding headers](reverse-proxy.md#addresses-of-visitors) to believe. If something else on the computer uses this
range, change `EDGE_SUBNET`.

## What is checked

`test_configuration.py` compares the networks of every container with this table. `test_scenarios.py` also tries
connections that must not work, such as from Nginx to PostgreSQL, from the gateway to Kafka and from a service to the
internet.
