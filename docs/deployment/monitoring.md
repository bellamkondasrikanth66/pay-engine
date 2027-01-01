# Monitoring the containers

The containers work without monitoring, which is off by default. It uses the files of
[Observability](../observability/overview.md): the same dashboards, rules and retention.

| Command            | Starts                                                         | For                                        |
| ------------------ | -------------------------------------------------------------- | ------------------------------------------ |
| `start`            | PayEngine only                                                 | Normal use                                 |
| `start monitoring` | Also Prometheus, Alertmanager, its local receiver and Grafana  | Noticing problems                          |
| `start full`       | Also Tempo, Loki and Alloy, and restarts the services so that they send traces and write log files | Examining a problem |

Each one is called as `./scripts/deploy-local.sh <command>`. `status` shows the addresses. The user for Grafana is
`admin`, and the password is in `.deploy/secrets/GRAFANA_PASSWORD`.

To stop only the monitoring, use `./scripts/deploy-local.sh monitoring stop`. After `start full`, a normal `start`
switches traces and log files off again.

```mermaid
flowchart LR
    subgraph services["network services"]
        S["api-gateway and<br/>six services"]
    end
    P["prometheus"] -->|"with the token"| S
    S -.->|"traces, only with full"| T["tempo"]
    S -.->|"log files, a shared volume"| A["alloy"] -.-> L["loki"]
    P --> M["alertmanager"] --> R["local receiver"]
    G["grafana<br/>127.0.0.1:3001"] --> P
    G -.-> T
    G -.-> L
```

![Prometheus with all seven services as healthy targets, each under the name of its container](images/prometheus-containers.png)

## Differences to development

- **Prometheus reaches the services by their names** in the private network `services`, and not through ports of the
  computer. [`prometheus-targets.yml`](../../infrastructure/deploy/prometheus-targets.yml) lists them.
- **Each request for metrics needs the token.** Without it, a service answers 401, and through Nginx the path does not
  exist at all.
- The monitoring is a Compose project of its own, `payengine-deploy-monitoring`, with its own volumes. Its ports
  differ from those of development, so both can be used.
- The containers write JSON to their output, which `logs` shows. Loki gets it from files instead, because reading the
  output of all containers would need access to the Docker socket.

## Security

Grafana, Prometheus and Alertmanager listen on `127.0.0.1` only. Prometheus and Alertmanager ask for no login, so these
ports must never become public. On a server, use an SSH tunnel.

## Memory

Basic monitoring needed [0.3 to 0.5 GB](resources.md#monitoring) in a short test. Plan 0.7 GB for it, and 1.3 GB for full
monitoring, which were measured over a longer time. With the 4 GB that Docker had here, full monitoring worked, but the
swap space of Docker's virtual machine was full. Give Docker more memory if you want to use it for longer.
