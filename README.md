# PayEngine

[![CI](https://github.com/bellamkondasrikanth66/pay-engine/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/bellamkondasrikanth66/pay-engine/actions/workflows/ci.yml)
[![Security](https://github.com/bellamkondasrikanth66/pay-engine/actions/workflows/security.yml/badge.svg?branch=main)](https://github.com/bellamkondasrikanth66/pay-engine/actions/workflows/security.yml)
[![Containers](https://github.com/bellamkondasrikanth66/pay-engine/actions/workflows/containers.yml/badge.svg?branch=main)](https://github.com/bellamkondasrikanth66/pay-engine/actions/workflows/containers.yml)

PayEngine is an event-driven distributed payment processing platform that
simulates financial transactions using virtual money.

It is a personal engineering project. It handles no real money and connects to
no banks or external payment gateways.

## Implementation status

**Phases 1 to 12B are implemented. There is no public server yet.** The account service manages customers and
accounts, the ledger service holds their balances in a double-entry ledger, and the
payment service pays and refunds by coordinating the two. The fraud service assesses every
payment with configurable demonstration rules before any money moves. The payment and ledger
services announce what happened in Apache Kafka, and the notification service turns payment
events into simulated notifications. The reconciliation service independently checks that payments
and the ledger agree, and operators decide about held and unclear payments. The API gateway is the
entrance for clients. It forwards approved requests only and limits them with Redis. The web frontend
shows all of this and makes payments through the gateway.

Anybody can try it without an account: **Launch Interactive Demo** gives each visitor a temporary, separate
[workspace](docs/architecture/demo-workspaces.md) with customers, virtual money and some payments. There is no public
installation yet, so this works on your own computer. With Docker, [three commands](docs/deployment/quick-start.md)
start everything in containers.

In the [Simulation Lab](docs/architecture/simulation-lab.md), a visitor runs ten scenarios with the real services, such
as five clicks on Pay, five payments at the same moment, or an answer that gets lost after the money has moved. Each
run draws the way of the money from the records of the services, can be replayed step by step without a new payment,
and proves its result with the ledger.

| Welcome page | Dashboard of a visitor |
| ------------ | ---------------------- |
| ![The welcome page](docs/frontend/images/welcome-light.png) | ![The overview page](docs/frontend/images/overview-light.png) |

| Simulation Lab | Result of a simulation |
| -------------- | ---------------------- |
| ![The Simulation Lab](docs/frontend/images/simulation-light.png) | ![Five concurrent payments](docs/frontend/images/simulation-concurrent-payments.png) |

| Area                                                      | Status      |
| --------------------------------------------------------- | ----------- |
| Maven multi-module build and seven runnable services      | Implemented |
| Local PostgreSQL with Docker Compose                      | Implemented |
| Customer creation and retrieval                           | Implemented |
| Account creation, retrieval, search, freeze and reactivate | Implemented |
| Automatic, empty ledger wallets for new accounts          | Implemented |
| OpenAPI documentation for the six business services       | Implemented |
| Double-entry ledger, balances and simulated deposits      | Implemented |
| Atomic transfers and full reversals                       | Implemented |
| Idempotent ledger postings                                | Implemented |
| Payment workflow, history, search and statistics          | Implemented |
| Full refunds                                              | Implemented |
| Idempotent payment and refund requests                    | Implemented |
| Recovery from lost responses, outages and restarts        | Implemented |
| Versioned payment and ledger events in Kafka              | Implemented |
| Transactional outbox with retries and crash recovery      | Implemented |
| Idempotent event consumption with a dead-letter topic     | Implemented |
| Simulated notifications                                   | Implemented |
| Rule-based fraud screening before each payment            | Implemented |
| Configurable, versioned rules and explained risk scores   | Implemented |
| Fraud alerts and statistics                               | Implemented |
| Approving or rejecting held payments                      | Implemented |
| Settling unknown outcomes with evidence from the ledger   | Implemented |
| Reconciliation through events and complete scans          | Implemented |
| Separate metrics for confirmed, inconclusive and acknowledged findings | Implemented |
| Findings, investigation cases and permanent audit         | Implemented |
| Local protection of operator functions                    | Implemented |
| Gateway with an explicit list of approved endpoints        | Implemented |
| Rate limits shared by all gateway instances               | Implemented |
| Timeouts, circuit breakers and unknown outcomes at the gateway | Implemented |
| Web frontend for payments, refunds, accounts, ledger, fraud, reconciliation and notifications | Implemented |
| Light and dark theme, from phones to wide screens         | Implemented |
| Repeatable synthetic demo data                            | Implemented |
| Anonymous demo sessions with CSRF protection and two time limits | Implemented |
| Separate workspaces, enforced by PostgreSQL row-level security | Implemented |
| Automatic preparation, reset and removal of demo workspaces | Implemented |
| Limits for visitors, workspaces and storage               | Implemented |
| Authenticated calls between services                      | Implemented |
| Simulation Lab with ten scenarios, timelines and verified results | Implemented |
| Diagrams of each scenario from recorded evidence, with a visual replay | Implemented |
| Controlled failures of single simulated payments, and recorded demonstrations | Implemented |
| Metrics, traces and structured logs of all services, without secrets or IDs as labels | Implemented |
| Optional monitoring stack with six Grafana dashboards and tested alerting rules | Implemented |
| Load tests in an isolated environment, with proof that all money is right | Implemented |
| The whole application in containers with one HTTPS entrance, private networks and secrets as files | Implemented |
| Tested recovery of the containers from killed services and outages of Kafka, Redis and PostgreSQL | Implemented |
| Automatic tests, security scans and image builds on GitHub for every change | Implemented |
| Versioned releases by digest, with checks, automatic return and rollback | Implemented |
| Consistent backups of all databases, and tested restoration | Implemented |
| Limits against overload, and alerts for disk and backups   | Implemented |
| Publishing of images and deployment from GitHub           | Prepared, switched off, never executed |
| A public server                                           | Planned     |

Demo visitors are anonymous. A session separates them from each other, but there are no user accounts. Operator
functions are off by default and work only on the same computer, with
[credentials of their own](docs/architecture/manual-review.md#operator-protection). The local setup opens the
development workspace to every program on your computer, so run it on your own machine only.
The containers contain no such access. [Security architecture](docs/architecture/security.md) says what is still missing
for a public server.

## Engineering objectives

- **Financial consistency:** every transfer posts balanced debit and credit
  entries in one database transaction.
- **Concurrency control:** simultaneous transfers cannot overdraw an account.
- **Idempotency:** retried requests and redelivered events have no additional
  financial effect.
- **Fault tolerance:** the failure of a supporting service does not corrupt
  financial state.
- **Reliable events:** state changes and the events that describe them cannot
  diverge.
- **Isolation:** what one visitor does can neither be seen nor influenced by another one, and a forgotten condition
  in a query shows too little instead of too much.
- **Independent verification:** what services claim is compared with each other, and a
  problem is reported instead of hidden or repaired silently.
- **Observability:** a payment can be traced across every service it touches, and nothing depends on the monitoring.

All of them are implemented.

## Architecture

```mermaid
flowchart TB
    UI["frontend"] --> GW["api-gateway"]
    GW <-->|"sessions, rate limits"| RED[("Redis")]

    GW --> ACC["account-service"]
    GW --> PAY["payment-service"]
    GW -->|"read only"| LED["ledger-service"]
    GW -->|"read only"| FRA
    GW --> NOT
    GW -->|"summary only"| REC

    PAY -->|"validate accounts"| ACC
    PAY -->|"assess risk"| FRA["fraud-service"]
    PAY -->|"post transfer"| LED
    LED -->|"check accounts"| ACC

    PAY -.->|"payment events"| K[["Apache Kafka"]]
    LED -.->|"ledger events"| K
    K -.->|"payment events"| NOT["notification-service"]
    K -.->|"payment events"| FRA
    K -.->|"payment and ledger events"| REC["reconciliation-service"]
    REC -->|"verify, read only"| PAY
    REC -->|"verify, read only"| LED
    OP["Operator"] -->|"review payments"| PAY
    OP -->|"investigate"| REC
```

Solid arrows are synchronous HTTP calls and dotted arrows are asynchronous
events. Each service that stores data owns a separate PostgreSQL database.
Events are written to an outbox in the same transaction as the change they describe,
so an outage of Kafka never stops or loses a payment. Clients use the gateway, which offers ledger data
for reading only. Operators work on the local computer and never through the gateway.
Each request, event and database connection belongs to one [workspace](docs/architecture/demo-workspaces.md).

Further reading:

- [System overview](docs/architecture/system-overview.md)
- [Service boundaries](docs/architecture/service-boundaries.md)
- [API gateway architecture](docs/architecture/api-gateway.md)
- [Demo workspaces](docs/architecture/demo-workspaces.md)
- [Simulation Lab](docs/architecture/simulation-lab.md)
- [Security architecture](docs/architecture/security.md)
- [Running on a small server](docs/architecture/small-server.md)
- [Distributed rate limiting](docs/architecture/distributed-rate-limiting.md)
- [Double-entry accounting](docs/architecture/double-entry-accounting.md)
- [Financial transaction flow](docs/architecture/financial-transaction-flow.md)
- [Payment orchestration](docs/architecture/payment-orchestration.md)
- [Payment recovery](docs/architecture/payment-recovery.md)
- [Fraud detection engine](docs/architecture/fraud-detection-engine.md)
- [Risk scoring](docs/architecture/risk-scoring.md)
- [Financial reconciliation](docs/architecture/financial-reconciliation.md)
- [Manual review](docs/architecture/manual-review.md)
- [Event-driven architecture](docs/architecture/event-driven-architecture.md)
- [Transactional outbox](docs/architecture/transactional-outbox.md)
- [Kafka event contracts](docs/architecture/kafka-event-contracts.md)
- [Event delivery guarantees](docs/architecture/event-delivery-guarantees.md)
- [PayEngine in containers](docs/deployment/overview.md)
- [Quick start with containers](docs/deployment/quick-start.md)
- [Operation of the containers](docs/deployment/operation.md)
- [Configuration and secrets of the containers](docs/deployment/configuration.md)
- [Networks of the containers](docs/deployment/networking.md)
- [Reverse proxy](docs/deployment/reverse-proxy.md)
- [Container images](docs/deployment/images.md)
- [Monitoring of the containers](docs/deployment/monitoring.md)
- [Resources of the containers](docs/deployment/resources.md)
- [Tests of the containers](docs/deployment/testing.md)
- [Troubleshooting the containers](docs/deployment/troubleshooting.md)
- [Server architecture](docs/deployment/server-architecture.md)
- [Deploying a release](docs/deployment/deployment.md)
- [Returning to an older release](docs/deployment/rollback.md)
- [Backup, restoration and disasters](docs/deployment/backup-and-restore.md)
- [Maintenance](docs/deployment/maintenance.md)
- [Protection against overload](docs/deployment/resource-protection.md)
- [Hardening and remaining threats](docs/deployment/security-hardening.md)
- [What a server at AWS would need](docs/deployment/aws-readiness.md)
- [CI/CD](docs/cicd/overview.md)
- [GitHub Actions](docs/cicd/github-actions.md)
- [Security scanning](docs/cicd/security-scanning.md)
- [Remaining findings](docs/cicd/remaining-findings.md)
- [Container images for releases](docs/cicd/container-images.md)
- [Release management](docs/cicd/release-management.md)
- [Observability](docs/observability/overview.md)
- [Metrics](docs/observability/metrics.md)
- [Grafana dashboards](docs/observability/grafana-dashboards.md)
- [Distributed tracing](docs/observability/distributed-tracing.md)
- [Centralized logging](docs/observability/centralized-logging.md)
- [Alerting](docs/observability/alerting.md)
- [Troubleshooting alerts](docs/observability/troubleshooting.md)
- [Resource sizing](docs/observability/resource-sizing.md)
- [Performance tests](docs/performance/methodology.md)
- [Benchmark results](docs/performance/benchmark-results.md)
- [Financial verification](docs/performance/financial-verification.md)
- [Frontend architecture](docs/frontend/frontend-architecture.md)
- [Design system](docs/frontend/design-system.md)
- [Frontend API integration](docs/frontend/api-integration.md)
- [Demo data](docs/frontend/demo-data.md)
- [Frontend testing](docs/frontend/testing.md)
- [API gateway](docs/api/api-gateway.md)
- [Demo sessions](docs/api/demo-sessions.md)
- [Simulation API](docs/api/simulations.md)
- [Frontend integration](docs/api/frontend-integration.md)
- [Account service API](docs/api/account-service.md)
- [Ledger service API](docs/api/ledger-service.md)
- [Payment service API](docs/api/payment-service.md)
- [Notification service API](docs/api/notification-service.md)
- [Fraud service API](docs/api/fraud-service.md)
- [Operator review API](docs/api/operator-review.md)
- [Reconciliation service API](docs/api/reconciliation-service.md)
- [Workspaces in the databases](docs/database/workspaces.md)
- [Account service database](docs/database/account-service.md)
- [Ledger service database](docs/database/ledger-service.md)
- [Payment service database](docs/database/payment-service.md)
- [Notification service database](docs/database/notification-service.md)
- [Fraud service database](docs/database/fraud-service.md)
- [Reconciliation service database](docs/database/reconciliation-service.md)
- [ADR 001: Microservices architecture](docs/adr/001-microservices-architecture.md)
- [ADR 002: Ledger as the financial source of truth](docs/adr/002-ledger-as-financial-source-of-truth.md)
- [ADR 003: Service database ownership](docs/adr/003-service-database-ownership.md)
- [ADR 004: Double-entry accounting](docs/adr/004-double-entry-accounting.md)
- [ADR 005: Financial concurrency control](docs/adr/005-financial-concurrency-control.md)
- [ADR 006: Durable idempotency](docs/adr/006-durable-idempotency.md)
- [ADR 007: Payment orchestration](docs/adr/007-payment-orchestration.md)
- [ADR 008: Payment idempotency](docs/adr/008-payment-idempotency.md)
- [ADR 009: Ambiguous outcome recovery](docs/adr/009-ambiguous-outcome-recovery.md)
- [ADR 010: Kafka event streaming](docs/adr/010-kafka-event-streaming.md)
- [ADR 011: Transactional outbox](docs/adr/011-transactional-outbox.md)
- [ADR 012: Idempotent event consumption](docs/adr/012-idempotent-event-consumption.md)
- [ADR 013: Rule-based fraud detection](docs/adr/013-rule-based-fraud-detection.md)
- [ADR 014: Synchronous risk assessment](docs/adr/014-synchronous-risk-assessment.md)
- [ADR 015: Fraud assessment concurrency](docs/adr/015-fraud-assessment-concurrency.md)
- [ADR 016: Independent financial reconciliation](docs/adr/016-independent-financial-reconciliation.md)
- [ADR 017: Manual payment authorization](docs/adr/017-manual-payment-authorization.md)
- [ADR 018: Historical reconciliation](docs/adr/018-historical-reconciliation.md)
- [ADR 019: Verified test artifacts](docs/adr/019-verified-test-artifacts.md)
- [ADR 020: Integration test isolation](docs/adr/020-integration-test-isolation.md)
- [ADR 021: Centralized API gateway](docs/adr/021-centralized-api-gateway.md)
- [ADR 022: Rate limiting with Redis](docs/adr/022-redis-rate-limiting.md)
- [ADR 023: Failure handling in the gateway](docs/adr/023-gateway-failure-handling.md)
- [ADR 024: Read endpoints for the frontend](docs/adr/024-read-endpoints-for-the-frontend.md)
- [ADR 025: Automatic wallets for new accounts](docs/adr/025-automatic-wallets.md)
- [ADR 026: Shared services with separate workspaces](docs/adr/026-shared-services-with-separate-workspaces.md)
- [ADR 027: Authenticated calls between services](docs/adr/027-authenticated-service-calls.md)
- [ADR 028: Workspaces in events](docs/adr/028-workspaces-in-events.md)
- [ADR 029: Anonymous visitor sessions](docs/adr/029-anonymous-visitor-sessions.md)
- [ADR 030: Preparing demo workspaces](docs/adr/030-demo-workspace-provisioning.md)
- [ADR 031: Ending and removing demo workspaces](docs/adr/031-demo-workspace-retirement.md)
- [ADR 032: Limits for demo visitors](docs/adr/032-demo-limits.md)
- [ADR 033: Simulation Lab](docs/adr/033-simulation-lab.md)
- [ADR 034: Controlled failures](docs/adr/034-controlled-failures.md)
- [ADR 035: Optional observability](docs/adr/035-optional-observability.md)
- [ADR 036: Protected metrics](docs/adr/036-protected-metrics.md)
- [ADR 037: Linked traces for asynchronous work](docs/adr/037-linked-traces.md)
- [ADR 038: One build for all service images](docs/adr/038-container-images.md)
- [ADR 039: One entrance and private networks](docs/adr/039-single-entrance-and-private-networks.md)
- [ADR 040: Secrets as files, and restrictions that nobody can switch off](docs/adr/040-secrets-as-files.md)
- [ADR 041: Automatic tests that trust nobody](docs/adr/041-github-actions-without-trust.md)
- [ADR 042: A release is a manifest with digests](docs/adr/042-releases-with-a-manifest.md)
- [ADR 043: A rollback never touches the databases](docs/adr/043-rollback-without-changing-databases.md)
- [ADR 044: Backups while all writers pause](docs/adr/044-backups-while-writers-pause.md)
- [ADR 045: A limit for simultaneous requests](docs/adr/045-limit-for-simultaneous-requests.md)
- [ADR 046: Corrected images of Kafka, PostgreSQL and Redis](docs/adr/046-corrected-images-of-others.md)

## Services

| Service                  | Port | Responsibility                                               |
| ------------------------ | ---- | ------------------------------------------------------------ |
| `api-gateway`            | 8080 | Demo sessions, approved endpoints and rate limits            |
| `account-service`        | 8081 | Customers, accounts, demo workspaces and simulations         |
| `payment-service`        | 8082 | Payment orchestration, idempotency, lifecycle and refunds    |
| `ledger-service`         | 8083 | Balances, double-entry ledger and atomic transfers           |
| `fraud-service`          | 8084 | Configurable fraud rules, risk scoring and alerts            |
| `notification-service`   | 8085 | Asynchronous simulated notifications                         |
| `reconciliation-service` | 8086 | Payment and ledger consistency verification                  |

The [frontend](frontend/README.md) uses port 5173.

## Technology stack

**In use:**

| Area           | Technologies                                                            |
| -------------- | ----------------------------------------------------------------------- |
| Backend        | Java 21, Spring Boot 4.2.1, Spring Data JPA, Spring Kafka, Flyway, Springdoc OpenAPI |
| Security       | Spring Security 7, PostgreSQL row-level security                        |
| Gateway        | Spring Cloud Gateway (Spring Cloud 2026.0.1), Spring Data Redis, Resilience4j |
| Frontend       | React 19, TypeScript, Vite, Tailwind CSS, shadcn/ui, TanStack Query, Recharts |
| Infrastructure | PostgreSQL 18, Apache Kafka 4.4 in KRaft mode, Redis 8.2, Nginx, Docker, Docker Compose |
| Testing        | JUnit, Mockito, Testcontainers, WireMock, JSON Schema validation, Vitest, Testing Library, Playwright |
| Observability  | Spring Boot Actuator, Micrometer, OpenTelemetry, Prometheus, Alertmanager, Grafana, Tempo, Loki, Alloy |
| Performance    | k6, Python                                                              |
| Build          | Maven 3.10.3 through the Maven Wrapper                                  |

**Planned:**

| Area           | Technologies                                                          |
| -------------- | --------------------------------------------------------------------- |
| Delivery       | GitHub Actions, AWS                                                   |

## Getting started

**Only want to use it?** Then you need Docker, but no Java and no Node.js:

```bash
./scripts/deploy-local.sh init
./scripts/deploy-local.sh build
./scripts/deploy-local.sh start     # then open https://localhost:8443
```

[Quick start with containers](docs/deployment/quick-start.md) explains this, and why the browser warns about the
certificate. **The rest of this chapter is for changing the code.** Both can exist next to each other, because they share
[nothing](docs/deployment/overview.md#containers-or-development).

### Prerequisites

- JDK 21 or later. The build always targets Java 21.
- Docker with Docker Compose, for PostgreSQL, Kafka, Redis and the integration tests.
- Node.js 22.22.2 or later, for the frontend.
- Git.

Maven is not required because the wrapper downloads it. Run every command from
the repository root. On Windows, use `mvnw.cmd` instead of `./mvnw`, and a Unix
shell such as Git Bash for the setup scripts.

### 1. Create the local configuration

```bash
./scripts/init-env.sh
```

This creates `.env` from [.env.example](.env.example) with random passwords. Git
ignores the file. If it already exists, the script adds only the settings that are
missing and keeps every existing line. Run it again after an update, because the services do not start without
their secrets.

These settings are for development on this computer. A server needs
[different ones](docs/architecture/security.md#development-and-deployment).

If port 5432 is already in use, change `POSTGRES_PORT` in `.env`. For Kafka's port 9092,
change both `KAFKA_PORT` and `KAFKA_BOOTSTRAP_SERVERS`. If you already run a Redis of your own on
port 6379, change `REDIS_PORT`.

### 2. Start PostgreSQL, Kafka and Redis

```bash
./scripts/provision-databases.sh
./scripts/provision-kafka.sh
docker compose up -d --wait redis
```

The scripts start the first two and create any database or topic that is missing. They are safe to
repeat, and they also upgrade an installation from an earlier phase without losing data.
Redis needs no preparation. Afterwards, `docker compose up -d --wait` is enough to start all three.

They accept connections from this machine only. The data of PostgreSQL and Kafka is kept in Docker volumes.
`docker compose stop` and `docker compose down` both preserve the data, but `docker compose down -v` **permanently
deletes it**. Redis holds nothing but rate limits and the sessions of demo visitors, which end with a restart. After an
update of PayEngine, `docker compose up -d --wait --force-recreate redis` applies changes to its login.

### 3. Start the services

Spring Boot does not read `.env` itself, so load it into the shell first. Start the
account service:

```bash
set -a; source .env; set +a
./mvnw -pl services/account-service -am spring-boot:run
```

Then start the ledger service in a second terminal:

```bash
set -a; source .env; set +a
./mvnw -pl services/ledger-service -am spring-boot:run
```

The payment service in a third:

```bash
set -a; source .env; set +a
./mvnw -pl services/payment-service -am spring-boot:run
```

The fraud service in a fourth. Without it, new payments wait and no money moves:

```bash
set -a; source .env; set +a
./mvnw -pl services/fraud-service -am spring-boot:run
```

And the notification service in a fifth:

```bash
set -a; source .env; set +a
./mvnw -pl services/notification-service -am spring-boot:run
```

The reconciliation service, if you want one, in a sixth:

```bash
set -a; source .env; set +a
./mvnw -pl services/reconciliation-service -am spring-boot:run
```

And the gateway, which is the address for clients, in one more:

```bash
set -a; source .env; set +a
./mvnw -pl services/api-gateway -am spring-boot:run
```

`-am` also builds the shared libraries that a service needs. All services accept connections from this machine
only. `SERVICE_ADDRESS` can change that for the services behind the gateway, but read
[Internal services stay private](docs/architecture/api-gateway.md#internal-services-stay-private) first.
Flyway creates or updates each service's tables during startup. In another terminal:

```bash
curl http://localhost:8080/actuator/health
curl http://localhost:8081/actuator/health
curl http://localhost:8082/actuator/health
curl http://localhost:8083/actuator/health
curl http://localhost:8084/actuator/health
curl http://localhost:8085/actuator/health
curl http://localhost:8086/actuator/health
```

| Service | Swagger UI                              | API guide                                |
| ------- | --------------------------------------- | ---------------------------------------- |
| Account | <http://localhost:8081/swagger-ui.html> | [Examples](docs/api/account-service.md)  |
| Payment | <http://localhost:8082/swagger-ui.html> | [Examples](docs/api/payment-service.md)  |
| Ledger  | <http://localhost:8083/swagger-ui.html> | [Examples](docs/api/ledger-service.md)   |
| Fraud   | <http://localhost:8084/swagger-ui.html> | [Examples](docs/api/fraud-service.md)    |
| Notification | <http://localhost:8085/swagger-ui.html> | [Examples](docs/api/notification-service.md) |
| Reconciliation | <http://localhost:8086/swagger-ui.html> | [Examples](docs/api/reconciliation-service.md) |

The gateway offers the approved endpoints of all services at <http://localhost:8080>. Its
[API guide](docs/api/api-gateway.md) lists them, and the [frontend guide](docs/api/frontend-integration.md#pay)
pays through it. The guides of the services call them directly.

### 4. Start the frontend

In another terminal:

```bash
cd frontend
npm ci
npm run dev
```

Open <http://localhost:5173> and choose:

- **Launch Interactive Demo** prepares a workspace with customers, money and payments. It needs all seven services
  and takes some seconds. Then open **Simulation Lab** in the navigation and
  [run a scenario](docs/architecture/simulation-lab.md#run-a-scenario).
- **Open it**, below the button, opens the development workspace. This link appears only on your own computer, with
  `LOCAL_DEVELOPMENT_ACCESS=true`. Everything that you create there stays.

The development workspace is empty at first. If you want synthetic customers, money and payments there, read what the
[demo data](docs/frontend/demo-data.md) contains and then run
`./scripts/seed-demo-data.sh --apply`. It writes into the databases of the running services, and
financial records cannot be deleted again.

### Learn more

The [payment guide](docs/api/payment-service.md#try-it) walks through a complete payment and refund. The [fraud
guide](docs/api/fraud-service.md#try-it) holds and blocks payments, and the [notification
guide](docs/api/notification-service.md#try-it) shows what the customers are told. The [review
guide](docs/api/operator-review.md#try-it) approves a held payment, and the [reconciliation
guide](docs/api/reconciliation-service.md#try-it) investigates a difference. To see recovery at work, stop the ledger
service, make a payment and start the ledger service again. To see the outbox at work, do the same with Kafka:

```bash
docker compose stop kafka
docker compose start kafka
```

### Watch it work

Optional, in containers of their own:

```bash
./scripts/observability.sh start        # Prometheus, Alertmanager and Grafana
./scripts/observability.sh start full   # also traces and logs
```

Open Grafana at <http://localhost:3000>. The login is `GRAFANA_USER` and `GRAFANA_PASSWORD` in `.env`. For traces and
logs, start the services with `SPRING_PROFILES_ACTIVE=observability`. See
[Observability](docs/observability/overview.md).

### Use less memory

`spring-boot:run` keeps a Maven process for every service. On a computer with little memory,
build the services once and run the JAR files with a smaller heap:

```bash
./mvnw package -DskipTests
```

Then use this in place of each `spring-boot:run` command, here for the payment service:

```bash
set -a; source .env; set +a
java -Xmx256m -jar services/payment-service/target/payment-service-0.1.0-SNAPSHOT.jar
```

Payments need only the account, ledger, payment and fraud services. Kafka and the notification
service can stay off, and events wait in the database until they run.

The reconciliation service needs only the payment and ledger services, and Kafka for quick
results. It can run from time to time instead of always. After a start, it reads the events that
Kafka kept and requests the runs that are due.

The gateway needs only Redis. Start just the services behind the endpoints that you use. Requests to the
others get `503`, and the rest works:

| To use                        | Start in addition to PostgreSQL, Redis and the gateway |
| ----------------------------- | ------------------------------------------------------ |
| Customers and accounts        | Account service                                        |
| Payments, refunds and balances | Account, ledger, payment and fraud services           |
| Notifications                 | Notification service and Kafka                         |
| Reconciliation summary        | Reconciliation service                                 |

The frontend works with any of these for the development workspace. The pages of missing services show an error, and the
others work. A demo workspace needs all of them.

### Build and test

```bash
./mvnw clean verify
```

Docker must be running. The integration tests start their own temporary PostgreSQL, Kafka and
Redis containers.

| Command                                                     | Runs                                 |
| ----------------------------------------------------------- | ------------------------------------ |
| `./mvnw clean verify`                                       | Every test in every service          |
| `./mvnw -pl services/payment-service -am verify`            | All tests of one service and the shared libraries |
| `./mvnw -pl services/payment-service -am test`              | The unit tests only                  |

The payment service's integration tests replace the account, fraud and ledger services with
local stubs, which can lose responses, refuse connections and answer slowly. They also
cover crashes, restarts and several service instances sharing one database. Tests of events
use a real broker, which they pause and make refuse messages. The reconciliation service's
tests create differences between a stub of both services and their own temporary database.
The gateway's tests use a real Redis, which they stop and freeze, and stubs in place of the services.

The frontend has [tests of its own](docs/frontend/testing.md):

| Command                                                     | Runs                                 |
| ----------------------------------------------------------- | ------------------------------------ |
| `npm test`, in `frontend/`                                  | Unit and component tests             |
| `npm run e2e`, in `frontend/`                               | Browser tests without a backend      |
| `./scripts/test-frontend-with-services.sh`                  | Browser tests with all services, in a temporary environment |

The [tests of the containers](docs/deployment/testing.md) start a deployment of their own and break its parts:

| Command                                                     | Runs                                 |
| ----------------------------------------------------------- | ------------------------------------ |
| `./scripts/test-deployment.sh configuration`                | Settings, networks, secrets and private files, without starting anything |
| `./scripts/test-deployment.sh scenarios`                    | The application in containers, with failures |
| `./scripts/test-deployment.sh monitoring`                   | Metrics, dashboards, and alerts that are sent and resolved |
| `./scripts/test-deployment.sh releases`                     | Updates, failed updates, rollback, backup and restoration |

The [performance tests](docs/performance/methodology.md) are not part of any build. They start a second, isolated
PayEngine with its own databases.

#### Tests never touch the development data

This holds for Maven, for a single test in an IDE and for a shell in which `.env` is loaded:

- Applications in tests ignore inherited environment variables.
- A database, broker, Redis or service that a test does not name gets the address
  `test-must-name-this-dependency.invalid` instead of the default on `localhost`.
- This also applies to further instances that a test starts or restarts.

In an IDE, import the whole project so that `libs/test-isolation` is on the test classpath. No run
configuration or variable is needed. See
[ADR 020](docs/adr/020-integration-test-isolation.md).

### Troubleshooting

| Symptom                                       | Likely cause and fix                                                        |
| --------------------------------------------- | --------------------------------------------------------------------------- |
| `password authentication failed` at startup   | `.env` was not loaded into this shell. Repeat step 3.                       |
| `password authentication failed` for one service only | Its database does not exist yet. Repeat step 2.                     |
| `503 RATE_LIMITER_UNAVAILABLE`                | The gateway cannot use Redis. Start it, and load `.env` before the gateway. |
| `503 SERVICE_UNAVAILABLE` from the gateway    | The service behind this endpoint does not run. After its start, wait up to 10 seconds. |
| `404 ENDPOINT_NOT_AVAILABLE`                  | The endpoint is not [approved](docs/api/api-gateway.md#approved-endpoints) for clients, or an ID is not a UUID. |
| `429 RATE_LIMIT_EXCEEDED`                     | Wait for the seconds in `Retry-After`.                                      |
| `Unable to load ...MacOSDnsServerAddressStreamProvider` in the gateway's log | Harmless. The gateway uses the name resolution of the operating system instead. |
| Grafana shows no data at all                  | `METRICS_TOKEN` was added after the services were started. Load `.env` and start them again. |
| No traces or logs in Grafana                  | The services run without `SPRING_PROFILES_ACTIVE=observability`, or only the profile `monitoring` was started. |
| `401 SESSION_REQUIRED` with `curl`            | Add the header `X-Development-Access: true`, or [launch a demo](docs/api/demo-sessions.md#try-it). |
| `503 SESSION_STORE_UNAVAILABLE`               | As for `RATE_LIMITER_UNAVAILABLE`. After an update, recreate Redis as in step 2. |
| `503 DEMO_CAPACITY_REACHED`                   | All demo workspaces are in use. They end after 30 minutes without activity. |
| "Preparing your sandbox" ends with a failure  | One of the seven services does not run. Start it and choose "Try again".    |
| `The secret of ... must be a random value` at startup | `.env` is from an earlier phase. Repeat step 1 and load it again.   |
| `psql` shows empty tables                     | [Name a workspace](docs/database/workspaces.md#look-into-a-database).       |
| `403` for a web page                          | Its address is not in `GATEWAY_ALLOWED_ORIGINS`.                            |
| The frontend says that the API gateway cannot be reached | The gateway does not run, or the page was not opened as `http://localhost:5173`. |
| "Opening wallet" stays at a new account       | The ledger service cannot be reached. Start it and wait up to 5 minutes. After 10 minutes, the page says "No wallet" instead. |
| "No wallet" at an account                      | As above, or it is older than the automatic wallets. Then [create one](docs/api/ledger-service.md#create-their-ledger-wallets). |
| A payment stays in `FRAUD_REVIEW`             | It is held on purpose. An operator can [decide about it](docs/api/operator-review.md). |
| `403 OPERATOR_MODE_DISABLED`                  | Operator functions are off. [Enable them](docs/api/operator-review.md#enable-operator-mode). |
| `payengine.operator.password must be ...` at startup | Operator mode is on without a strong password. Run `./scripts/init-env.sh`. |
| A reconciliation run is `PARTIAL`             | A service was unavailable for too long. Start it. The next run covers the same period again. |
| `405` when changing a fraud rule              | The fraud service runs without the [`local` profile](docs/api/fraud-service.md#change-a-rule). |
| `503 ACCOUNT_SERVICE_UNAVAILABLE`             | The account service cannot be reached. Start it on port 8081.               |
| A payment stays in `RETRY_SCHEDULED`          | The account, fraud or ledger service cannot be reached. Start it and wait.         |
| `Could not find artifact com.payengine:...`   | Add `-am` to the Maven command.                                             |
| `test-must-name-this-dependency.invalid` in a test | The test starts an application without naming its container. Pass its address to the application. |
| Payments succeed but no notifications appear  | Kafka or the notification service is not running. Start it and wait.        |
| `UNKNOWN_TOPIC_OR_PARTITION` in a log         | The topics do not exist yet. Run `./scripts/provision-kafka.sh`.            |
| Notifications are missing for one payment     | [Look for a dead letter](docs/architecture/event-delivery-guarantees.md#replaying-a-dead-letter). |
| `address already in use` from Docker          | Another program uses the port. Change `POSTGRES_PORT`, `KAFKA_PORT` or `REDIS_PORT` in `.env`. |
| `required variable ... is missing a value`    | `.env` is missing or from an earlier phase. Repeat step 1.                  |
| `NoClassDefFoundError` or missing test classes | An IDE rebuilt `target` during the build. Run the command again.            |

## Project structure

```text
pay-engine/
├── contracts/          Schemas and examples of the Kafka events
├── docs/
│   ├── adr/            Architecture decision records
│   ├── api/            API guides
│   ├── architecture/   System and service documentation
│   ├── cicd/           Workflows, scans, images and releases
│   ├── database/       Database documentation
│   ├── deployment/     The application in containers
│   ├── frontend/       Design, architecture and tests of the frontend
│   ├── observability/  Metrics, traces, logs, alerts and runbooks
│   └── performance/    Load tests and their results
├── frontend/           Web application
├── infrastructure/     Images, reverse proxy, start scripts of database, topics and Redis, monitoring
├── libs/               Shared technical code: workspaces, transactional outbox, observability, operator access, test isolation
├── performance/        Load tests in an isolated environment
├── scripts/            Local setup, containers, monitoring, demo data, dead-letter replay, test evidence and environment
├── services/           One Maven module per service
├── docker-compose.yml         PostgreSQL, Kafka and Redis for development
├── docker-compose.deploy.yml  The whole application in containers
├── docker-compose.server.yml  What a release changes in it
├── .env.example               Supported environment variables
├── .env.deploy.example        Settings of the containers
├── mvnw, mvnw.cmd      Maven Wrapper
└── pom.xml             Parent project and dependency versions
```

## Roadmap

| Phase | Scope                                               | Status   |
| ----- | --------------------------------------------------- | -------- |
| 1     | Project architecture and scaffolding                | Complete |
| 2     | PostgreSQL and account service                      | Complete |
| 3     | Double-entry ledger service                         | Complete |
| 4     | Payment service and idempotency                     | Complete |
| 5     | Kafka, transactional outbox and notifications       | Complete |
| 6     | Fraud detection engine                              | Complete |
| 7     | Failure recovery and reconciliation                 | Complete |
| 8     | API gateway, Redis and rate limiting                | Complete |
| 9     | React financial dashboard                           | Complete |
| 9.1   | Refined dashboard and secure interactive demo       | Complete |
| 10    | Interactive Simulation Lab                          | Complete |
| 10.1  | Simulation diagrams and visual replay               | Complete |
| 11    | Monitoring, tracing and performance testing         | Complete |
| 12A   | The whole application in containers                 | Complete |
| 12B   | CI/CD, releases, backups and hardening              | Complete |
| 12C   | A public server and final documentation             | Planned  |
