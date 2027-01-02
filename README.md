# PayEngine

**Distributed payment processing with a double-entry ledger, built to stay correct when requests repeat, answers get
lost and services fail.**

### [Live demo: payengine.srikanthbellamkonda.com](https://payengine.srikanthbellamkonda.com)

Choose **Launch Interactive Demo**. It needs no registration, and every visitor gets a separate sandbox.

[![CI](https://github.com/bellamkondasrikanth66/pay-engine/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/bellamkondasrikanth66/pay-engine/actions/workflows/ci.yml)
[![Security](https://github.com/bellamkondasrikanth66/pay-engine/actions/workflows/security.yml/badge.svg?branch=main)](https://github.com/bellamkondasrikanth66/pay-engine/actions/workflows/security.yml)
[![Containers](https://github.com/bellamkondasrikanth66/pay-engine/actions/workflows/containers.yml/badge.svg?branch=main)](https://github.com/bellamkondasrikanth66/pay-engine/actions/workflows/containers.yml)

> **All money is virtual.** PayEngine is a personal engineering project. It moves no real money, connects to no bank,
> card network or payment provider, and is not a financial service. Please do not enter real personal or payment data.

![The welcome page of PayEngine](docs/frontend/images/welcome-light.png)

[Overview](#overview) · [Key features](#key-features) · [Screenshots](#screenshots) · [Sandbox](#the-interactive-sandbox) ·
[Architecture](#architecture) · [Technology](#technology-stack) · [Run it](#getting-started) ·
[Testing](#testing-and-verification) · [Deployment](#deployment) · [Status](#project-status) · [Documentation](#documentation)

## Overview

Moving money between two accounts is easy until something goes wrong: a customer clicks twice, two payments use the same
balance at the same moment, or the ledger posts a transfer and its answer never arrives. PayEngine is a working system
that handles these cases and shows how.

Seven Spring Boot services process each payment. The payment service coordinates it, the fraud service assesses it, and
the ledger service moves the money in one database transaction. Events in Kafka lead to notifications and to an independent
reconciliation, which compares what the services claim. A React application shows all of it.

## Key features

| Problem                                   | Solution                                                                                     |
| ----------------------------------------- | -------------------------------------------------------------------------------------------- |
| Money must never appear or disappear      | [Double-entry ledger](docs/architecture/double-entry-accounting.md) with balanced, immutable entries and constraints in the database |
| The same request arrives several times    | [Durable idempotency keys](docs/adr/008-payment-idempotency.md): one financial effect, and the same answer |
| Several payments use one balance at once  | [Row locks in a fixed order](docs/adr/005-financial-concurrency-control.md), so that no account is overdrawn |
| The ledger has posted, but its answer is lost | [Recovery](docs/architecture/payment-recovery.md) looks for the transfer by its reference and does not pay again |
| The database and Kafka could disagree     | [Transactional outbox](docs/architecture/transactional-outbox.md), idempotent consumers and a dead-letter topic |
| Suspicious payments                       | [Configurable, versioned rules](docs/architecture/fraud-detection-engine.md) that allow, hold or block a payment before money moves, with an explained score |
| Silent differences between services       | [Independent reconciliation](docs/architecture/financial-reconciliation.md) that reports and never repairs silently |
| Strangers share one installation          | [Separate workspaces](docs/architecture/demo-workspaces.md), enforced by PostgreSQL row-level security |
| Overload and misuse                       | [Gateway](docs/architecture/api-gateway.md) with a list of approved endpoints, sessions, CSRF protection, and quotas in Redis |
| A problem in operation                    | [Metrics, traces, logs, dashboards and alerts](docs/observability/overview.md), all optional  |

## Screenshots

| Dashboard of a visitor | Simulation Lab |
| ---------------------- | -------------- |
| ![The overview page](docs/frontend/images/overview-light.png) | ![The Simulation Lab](docs/frontend/images/simulation-light.png) |

| A lost answer, recovered without a second transfer | One payment, traced through five services |
| -------------------------------------------------- | ---------------------------------------- |
| ![The result of the scenario Lost Payment Response](docs/frontend/images/simulation-lost-response.png) | ![A trace of a payment in Grafana](docs/observability/images/trace-payment.png) |

<details>
<summary>More screenshots</summary>

| Payment | Ledger |
| ------- | ------ |
| ![Details of a payment](docs/frontend/images/payment.png) | ![The ledger](docs/frontend/images/ledger.png) |

| Fraud monitor | Reconciliation |
| ------------- | -------------- |
| ![The fraud monitor](docs/frontend/images/fraud.png) | ![The reconciliation page](docs/frontend/images/reconciliation.png) |

| Dark theme | Grafana |
| ---------- | ------- |
| ![The overview page in the dark theme](docs/frontend/images/overview-dark.png) | ![The Grafana dashboard for the whole system](docs/observability/images/dashboard-overview.png) |

</details>

## The interactive sandbox

**Launch Interactive Demo** creates a temporary workspace with five customers, seven accounts, $25,000 of virtual money and
some payments. The real services process everything that happens in it.

- **Isolated.** The workspace comes from an anonymous session and never from a request. PostgreSQL shows each
  connection only the rows of its workspace, so a visitor can neither see nor change what belongs to another one.
- **Temporary.** It ends after 30 minutes without activity or after two hours, and its records are deleted an hour later.
- **Limited.** The numbers of visitors, launches, payments and amounts are [limited](docs/adr/032-demo-limits.md). If all
  places are taken, the page says when to try again.
- **No operator functions.** A payment that is held for review stays held.

In the [Simulation Lab](docs/architecture/simulation-lab.md), a visitor runs ten scenarios, such as five identical requests at
once, five payments that compete for one balance, a lost answer, or a refund. Each run is drawn from the records of the
services, proves its result with the ledger and can be replayed without a new payment. In three of the scenarios, one
failure is caused on purpose, and the page says so.

## Architecture

```mermaid
flowchart TB
    B["Browser"] --> WEB["web: Nginx<br/>React application"]
    WEB -->|"/api"| GW["api-gateway"]
    GW <-->|"sessions, quotas"| RED[("Redis")]

    GW --> ACC["account-service"]
    GW --> PAY["payment-service"]
    GW -->|"read only"| LED["ledger-service"]
    GW -->|"read only"| FRA["fraud-service"]
    GW --> NOT["notification-service"]
    GW -->|"summary only"| REC["reconciliation-service"]

    PAY -->|"1. check accounts"| ACC
    PAY -->|"2. assess risk"| FRA
    PAY -->|"3. post transfer"| LED
    LED -->|"check accounts"| ACC

    PAY -.->|"payment events"| K[["Apache Kafka"]]
    LED -.->|"ledger events"| K
    K -.-> NOT
    K -.-> FRA
    K -.-> REC
    REC -->|"verify, read only"| PAY
    REC -->|"verify, read only"| LED
```

Solid arrows are HTTP calls, dotted ones are events. Six services own one PostgreSQL database each and never read the
tables of another one. Events are written to an outbox in the same transaction as the change they describe, so an outage of
Kafka neither stops nor loses a payment. The gateway offers ledger data for reading only.

| Service                  | Port | Responsibility                                               |
| ------------------------ | ---- | ------------------------------------------------------------ |
| `api-gateway`            | 8080 | Demo sessions, approved endpoints and rate limits            |
| `account-service`        | 8081 | Customers, accounts, demo workspaces and simulations         |
| `payment-service`        | 8082 | Payment orchestration, idempotency, lifecycle and refunds    |
| `ledger-service`         | 8083 | Balances, double-entry ledger and atomic transfers           |
| `fraud-service`          | 8084 | Configurable fraud rules, risk scoring and alerts            |
| `notification-service`   | 8085 | Asynchronous simulated notifications                         |
| `reconciliation-service` | 8086 | Payment and ledger consistency verification                  |

The ports are those of local development. In a deployment, no service publishes one.

**Good places to start reading:** [system overview](docs/architecture/system-overview.md),
[payment recovery](docs/architecture/payment-recovery.md), [security architecture](docs/architecture/security.md), and the
decisions about [recovery](docs/adr/009-ambiguous-outcome-recovery.md),
[the outbox](docs/adr/011-transactional-outbox.md) and
[workspaces](docs/adr/026-shared-services-with-separate-workspaces.md).

## Technology stack

| Area           | Technologies                                                            |
| -------------- | ----------------------------------------------------------------------- |
| Backend        | Java 21, Spring Boot 4.2.1, Spring Data JPA, Spring Kafka, Spring Security 7, Flyway, Springdoc OpenAPI |
| Gateway        | Spring Cloud Gateway (Spring Cloud 2026.0.1), Spring Data Redis, Resilience4j |
| Frontend       | React 19, TypeScript, Vite, Tailwind CSS, shadcn/ui, TanStack Query, Recharts |
| Data           | PostgreSQL 18, Apache Kafka 4.4 in KRaft mode, Redis 8.2                |
| Testing        | JUnit, Mockito, Testcontainers, WireMock, Vitest, Testing Library, Playwright, k6 |
| Observability  | Micrometer, OpenTelemetry, Prometheus, Alertmanager, Grafana, Tempo, Loki, Alloy |
| Delivery       | Docker, Docker Compose, Nginx, GitHub Actions, GitHub Container Registry, AWS EC2, Cloudflare Tunnel |
| Build          | Maven through the Maven Wrapper, Docker Buildx                          |

## Getting started

### Run the whole application

You need Docker with Compose and at least 4 GB of memory for it, but no Java and no Node.js:

```bash
git clone https://github.com/bellamkondasrikanth66/pay-engine.git
cd pay-engine
./scripts/deploy-local.sh init      # settings, random secrets and a local certificate
./scripts/deploy-local.sh build
./scripts/deploy-local.sh start     # then open https://localhost:8443
./scripts/deploy-local.sh stop      # keeps all data
```

The browser warns about the certificate, because this deployment has created it itself. The
[quick start](docs/deployment/quick-start.md) explains this and all other commands.

### Work on the code

You need JDK 21 or later, Node.js 22.22.2 or later, and Docker.

```bash
./scripts/init-env.sh               # creates .env with random passwords
./scripts/provision-databases.sh    # PostgreSQL
./scripts/provision-kafka.sh        # Kafka
docker compose up -d --wait redis
```

Then start each service in a terminal of its own, and the frontend in another one:

```bash
set -a; source .env; set +a
./mvnw -pl services/account-service -am spring-boot:run
```

```bash
cd frontend && npm ci && npm run dev    # http://localhost:5173
```

The [development guide](docs/development.md) has every step, the Swagger addresses, ways to save memory, and help with
typical problems. This setup opens the development workspace to every program on your computer, so never put it on a server.

## Testing and verification

Results on GitHub for commit `a78e498`, from which release `1.0.0-rc.1` was built:

| Check                                          | Result                                                   |
| ---------------------------------------------- | -------------------------------------------------------- |
| Backend, unit and integration tests            | 2,006 of 2,006 passed. Coverage: 97.0 % of lines, 85.9 % of branches |
| Frontend, unit and component tests             | 490 of 490 passed                                        |
| Browser tests                                  | 74 of 74 passed in Chromium, 74 of 74 in Firefox         |
| Browser tests with all real services           | 9 of 9 passed                                            |
| Deployment in containers with failures, on x86 and ARM | Passed: killed services, outages of Kafka, Redis and PostgreSQL |
| Releases, on x86 and ARM                       | Passed: update, failed update, rollback, backup and restoration |
| CodeQL, secret scan, dependency and image scans | No secret found, and no known vulnerability with a correction in the images of the application. Three findings in the code are [accepted with a reason](docs/cicd/security-scanning.md#exceptions). The optional monitoring has [44 high findings](docs/cicd/remaining-findings.md) |

The integration tests use real PostgreSQL, Kafka and Redis containers. After each failure and each load test, a program
[reads all databases](docs/performance/financial-verification.md) and checks that debits equal credits, no balance is
negative, and every completed payment has exactly one transfer. It has found no difference.

With ten visitors who paid at the same moment, 95 percent of the payments were finished within 710 ms. That was
[measured on a laptop](docs/performance/benchmark-results.md) and says nothing about the public server.

```bash
./mvnw clean verify                             # backend. Docker must be running
cd frontend && npm test && npm run e2e          # frontend, without a backend
```

## Deployment

```mermaid
flowchart LR
    TAG["Tag v1.0.0-rc.1"] --> GHA["GitHub Actions<br/>build, scan, sign"]
    GHA --> REG[("GitHub Container Registry<br/>11 images, x86 and ARM")]
    V["Visitor"] -->|"HTTPS"| CF["Cloudflare"]
    CF <-->|"Cloudflare Tunnel"| EC2
    subgraph EC2["AWS EC2, Docker Compose"]
        APP["web"] --> REST["gateway, services,<br/>PostgreSQL, Kafka, Redis"]
    end
    REG -->|"images by digest"| EC2
```

- The workflow builds a release only from a commit on `main` that has passed all tests and scans.
- A release names each image by its digest. It is deployed with checks, a smoke test and an automatic return to the
  previous version. See [deploying a release](docs/deployment/deployment.md).
- Only Nginx publishes a port, on `127.0.0.1`. The tunnel connects from the inside, so the server needs no open port for the
  web.
- Containers run without root and without Linux capabilities, and secrets are files that are never in an image.

The [project handover](docs/PROJECT_HANDOVER.md) describes operation, backups, monitoring and troubleshooting.

## Project status

All planned phases are complete. Release candidate `1.0.0-rc.1` has been public since January 2, 2027.

**Known limits:** one server without redundancy, full refunds only, US dollars only, anonymous demo sessions instead of user
accounts, and no independent security review. It is a demonstration and not ready for real money. The
[handover](docs/PROJECT_HANDOVER.md#known-limitations) has the complete list and possible next steps.

## Documentation

- [Project handover](docs/PROJECT_HANDOVER.md): status, operation, releases, backups and limits
- [Local development](docs/development.md): running, changing and testing the code
- [Frontend](frontend/README.md) and [load tests](performance/README.md): their own introductions

<details>
<summary><b>Architecture</b> (20)</summary>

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

</details>

<details>
<summary><b>Deployment and operation</b> (19)</summary>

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
- [Server at AWS](docs/deployment/aws-readiness.md)

</details>

<details>
<summary><b>CI/CD and releases</b> (6)</summary>

- [CI/CD](docs/cicd/overview.md)
- [GitHub Actions](docs/cicd/github-actions.md)
- [Security scanning](docs/cicd/security-scanning.md)
- [Remaining findings](docs/cicd/remaining-findings.md)
- [Container images for releases](docs/cicd/container-images.md)
- [Release management](docs/cicd/release-management.md)

</details>

<details>
<summary><b>Observability</b> (8)</summary>

- [Observability](docs/observability/overview.md)
- [Metrics](docs/observability/metrics.md)
- [Grafana dashboards](docs/observability/grafana-dashboards.md)
- [Distributed tracing](docs/observability/distributed-tracing.md)
- [Centralized logging](docs/observability/centralized-logging.md)
- [Alerting](docs/observability/alerting.md)
- [Troubleshooting alerts](docs/observability/troubleshooting.md)
- [Resource sizing](docs/observability/resource-sizing.md)

</details>

<details>
<summary><b>Performance</b> (3)</summary>

- [Performance tests](docs/performance/methodology.md)
- [Benchmark results](docs/performance/benchmark-results.md)
- [Financial verification](docs/performance/financial-verification.md)

</details>

<details>
<summary><b>Frontend</b> (5)</summary>

- [Frontend architecture](docs/frontend/frontend-architecture.md)
- [Design system](docs/frontend/design-system.md)
- [Frontend API integration](docs/frontend/api-integration.md)
- [Demo data](docs/frontend/demo-data.md)
- [Frontend testing](docs/frontend/testing.md)

</details>

<details>
<summary><b>APIs</b> (11)</summary>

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

</details>

<details>
<summary><b>Databases</b> (7)</summary>

- [Workspaces in the databases](docs/database/workspaces.md)
- [Account service database](docs/database/account-service.md)
- [Ledger service database](docs/database/ledger-service.md)
- [Payment service database](docs/database/payment-service.md)
- [Notification service database](docs/database/notification-service.md)
- [Fraud service database](docs/database/fraud-service.md)
- [Reconciliation service database](docs/database/reconciliation-service.md)

</details>

<details>
<summary><b>Architecture decision records</b> (46)</summary>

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

</details>

## Project structure

```text
pay-engine/
├── contracts/          Schemas and examples of the Kafka events
├── docs/               Architecture, APIs, databases, operation and 46 decision records
├── frontend/           React application
├── infrastructure/     Images, reverse proxy, databases, topics, monitoring and release tools
├── libs/               Shared technical code: workspaces, outbox, observability, operator access, test isolation
├── performance/        Load tests in an isolated environment
├── scripts/            Setup, containers, releases, backups and monitoring
├── services/           One Maven module per service
├── docker-compose.yml         PostgreSQL, Kafka and Redis for development
├── docker-compose.deploy.yml  The whole application in containers
└── docker-compose.server.yml  What a release changes in it
```
