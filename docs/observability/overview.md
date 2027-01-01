# Observability

Metrics, traces and logs show what the seven services do. All of it is optional: PayEngine works in the same way if
nobody collects anything. [ADR 035](../adr/035-optional-observability.md) explains why.

```mermaid
flowchart LR
    S["7 services"] -- "/actuator/prometheus, with a token" --> P[Prometheus]
    S -- "traces, OTLP" --> T[Tempo]
    S -- "JSON files" --> A[Alloy] --> L[Loki]
    P -- "alerts" --> M[Alertmanager] --> R["Local receiver"]
    P --> G[Grafana]
    T --> G
    L --> G
```

| Document                                      | What it answers                                             |
| --------------------------------------------- | ----------------------------------------------------------- |
| [Metrics](metrics.md)                         | What is measured, and what a number does not say            |
| [Dashboards](grafana-dashboards.md)           | Where to look first                                         |
| [Tracing](distributed-tracing.md)             | How one payment moves through the services                  |
| [Logging](centralized-logging.md)             | How to find the log lines of one request                    |
| [Alerting](alerting.md)                       | What is reported, and when                                  |
| [Troubleshooting](troubleshooting.md)         | What to do about each alert                                 |
| [Resource sizing](resource-sizing.md)         | How much memory each configuration needs                    |

## Starting it

```bash
./scripts/init-env.sh                  # once, adds the missing settings to .env
./scripts/observability.sh start       # Prometheus, Alertmanager and Grafana
./scripts/observability.sh start full  # also Tempo, Loki and Alloy
```

| Address                 | What                                                                                     |
| ----------------------- | ---------------------------------------------------------------------------------------- |
| `http://localhost:3000` | Grafana. The login is `GRAFANA_USER` and `GRAFANA_PASSWORD` in `.env`                     |
| `http://localhost:9090` | Prometheus                                                                               |
| `http://localhost:9093` | Alertmanager                                                                             |

Metrics work at once, because every service offers them. **Traces and log files need the Spring profile
`observability`,** so the services have to be started with it:

```bash
SPRING_PROFILES_ACTIVE=observability ./mvnw -pl services/payment-service spring-boot:run
```

For the application in containers, use `./scripts/deploy-local.sh start monitoring` [instead](../deployment/monitoring.md).

Other commands:

```bash
./scripts/observability.sh status   # which services Prometheus reaches
./scripts/observability.sh alerts   # what the local receiver was told
./scripts/observability.sh check    # validates all files and tests the alerting rules
./scripts/observability.sh stop     # keeps what was stored
```

Prometheus shows the services that it reaches, too:

![The services as targets of Prometheus](images/prometheus-targets.png)

## Settings

| Setting                        | Default                          | Meaning                                                        |
| ------------------------------ | -------------------------------- | -------------------------------------------------------------- |
| `METRICS_TOKEN`                | random                           | What Prometheus proves its identity with. At least 32 characters |
| `GRAFANA_USER`, `GRAFANA_PASSWORD` | `admin`, random              | The only login. There is no anonymous access                    |
| `LOG_DIRECTORY`                | `logs` in the repository         | Where the JSON files are written                                |
| `TRACING_SAMPLING_PROBABILITY` | `0.1`                            | The share of requests that are recorded. Use `1` to examine something |
| `TRACING_ENDPOINT`             | `http://localhost:4318/v1/traces` | Where traces are sent                                          |
| `METRICS_SAMPLING_INTERVAL`    | `15s`                            | How often a service asks its database for values                |
| `PROMETHEUS_RETENTION`, `PROMETHEUS_RETENTION_SIZE` | `48h`, `512MB` | Whichever is reached first                        |

## What is limited

| What                 | Limit                                                                                        |
| -------------------- | -------------------------------------------------------------------------------------------- |
| Metrics              | 48 hours or 512 MB. A service with more than 6,000 series is refused                          |
| Traces               | 48 hours. A service keeps at most 1,024 finished spans in memory and drops the rest           |
| Logs in Loki         | 48 hours                                                                                     |
| Log files            | About 40 MB for each service                                                                 |
| Containers           | Each one has a limit for memory and processor                                                |

## Security

- **Every port is bound to this computer.** Grafana, Prometheus and Alertmanager are not reachable from the network, and
  no page of PayEngine links to them. Tempo and Loki have no port for queries at all. Only Grafana can read them.
- **The containers have no special rights.** All capabilities are dropped, none of them sees the Docker socket, and
  Alloy can read only the folder with PayEngine's log files.
- **Prometheus has a token for the metrics and nothing else.** It has no access to a database, Kafka or Redis, and the
  token opens no other address. In development, programs on this computer can read metrics without it. On a server, with
  `LOCAL_DEVELOPMENT_ACCESS=false`, nobody can. See [ADR 036](../adr/036-protected-metrics.md).
- **The gateway forwards none of it.** Requests of visitors cannot reach `/actuator` of any service.
- **Metrics, traces and logs contain no secrets and no personal data.** [Tests](#tests) check this.

## Health

| Address                       | Answers 200 if                                | For                              |
| ----------------------------- | --------------------------------------------- | -------------------------------- |
| `/actuator/health/liveness`   | the process works                             | Restarting a broken process      |
| `/actuator/health/readiness`  | its own database answers, or Redis for the gateway | Deciding whether it gets requests |

Another service that does not answer changes neither of them. Otherwise one stopped service would make all others
look broken, and restarts would not help any of them.

## Tests

| What is proved                                                                   | Where                                          |
| -------------------------------------------------------------------------------- | ---------------------------------------------- |
| On a server, only a collector with the token can read metrics, and never through a proxy | `MetricsTokenTest`, `ServiceAccessTest`, `DemoSessionIT` |
| Failed transactions, repetitions and recovery do not count twice                 | `PaymentMetricsIT` and its counterparts         |
| Traces continue across services, and are linked after an event or a recovery      | `PaymentTracesIT`, `NotificationTracesIT`, `TracesIT` |
| Secrets, headers and addresses with IDs do not appear in traces                   | `TracingTest` and the tests above      |
| Secrets are masked in logs                                                        | `LogMaskingTest`                                |
| The application works if the collector cannot be reached                          | `TracesIT`                                      |
| Alerts fire and end when they should                                              | `infrastructure/observability/prometheus/tests` |
