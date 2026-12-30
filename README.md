# PayEngine

PayEngine is an event-driven distributed payment processing platform that
simulates financial transactions using virtual money.

It is a personal engineering project. It handles no real money and connects to
no banks or external payment gateways.

## Implementation status

**Phases 1 to 3 are implemented.** The account service manages customers and
accounts, and the ledger service holds their balances in a double-entry ledger. The
other five services start and report their health but contain no business
functionality yet.

| Area                                                      | Status      |
| --------------------------------------------------------- | ----------- |
| Maven multi-module build and seven runnable services      | Implemented |
| Local PostgreSQL with Docker Compose                      | Implemented |
| Customer creation and retrieval                           | Implemented |
| Account creation, retrieval, search, freeze and reactivate | Implemented |
| OpenAPI documentation for the account and ledger services | Implemented |
| Double-entry ledger, balances and simulated deposits      | Implemented |
| Atomic transfers and full reversals                       | Implemented |
| Idempotent ledger postings                                | Implemented |
| Payment workflow, refunds and payment idempotency         | Planned     |
| Kafka events and notifications                            | Planned     |
| Fraud detection and reconciliation                        | Planned     |
| Gateway routing, rate limiting and correlation IDs        | Planned     |
| Financial dashboard and Simulation Lab                    | Planned     |
| Metrics, tracing, CI/CD and deployment                    | Planned     |

There is no authentication. Run the services on your own machine only.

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
- **Observability:** a payment can be traced across every service it touches.

The ledger service already provides the first two, and idempotency for its own
postings. The others are goals for the phases below.

## Target architecture

The diagram shows the planned system. Today only the account and ledger services
have functionality.

```mermaid
flowchart TB
    UI["Web frontend"] --> GW["api-gateway"]

    GW --> ACC["account-service"]
    GW --> PAY["payment-service"]
    GW -->|"read only"| LED["ledger-service"]

    PAY -->|"validate accounts"| ACC
    PAY -->|"assess risk"| FRA["fraud-service"]
    PAY -->|"post transfer"| LED
    LED -->|"check accounts"| ACC

    PAY -.->|"payment events"| K[["Apache Kafka"]]
    LED -.->|"ledger events"| K
    K -.-> NOT["notification-service"]
    K -.-> REC["reconciliation-service"]
```

Solid arrows are synchronous HTTP calls and dotted arrows are asynchronous
events. Each service that stores data owns a separate PostgreSQL database.
Clients can read ledger data through the gateway, but only the payment service
can request a transfer.

Further reading:

- [System overview](docs/architecture/system-overview.md)
- [Service boundaries](docs/architecture/service-boundaries.md)
- [Double-entry accounting](docs/architecture/double-entry-accounting.md)
- [Financial transaction flow](docs/architecture/financial-transaction-flow.md)
- [Account service API](docs/api/account-service.md)
- [Ledger service API](docs/api/ledger-service.md)
- [Account service database](docs/database/account-service.md)
- [Ledger service database](docs/database/ledger-service.md)
- [ADR 001: Microservices architecture](docs/adr/001-microservices-architecture.md)
- [ADR 002: Ledger as the financial source of truth](docs/adr/002-ledger-as-financial-source-of-truth.md)
- [ADR 003: Service database ownership](docs/adr/003-service-database-ownership.md)
- [ADR 004: Double-entry accounting](docs/adr/004-double-entry-accounting.md)
- [ADR 005: Financial concurrency control](docs/adr/005-financial-concurrency-control.md)
- [ADR 006: Durable idempotency](docs/adr/006-durable-idempotency.md)

## Services

| Service                  | Port | Responsibility                                               |
| ------------------------ | ---- | ------------------------------------------------------------ |
| `api-gateway`            | 8080 | Request routing, rate limiting and correlation IDs           |
| `account-service`        | 8081 | Customer profiles, account metadata and account status       |
| `payment-service`        | 8082 | Payment orchestration, idempotency, lifecycle and refunds    |
| `ledger-service`         | 8083 | Balances, double-entry ledger and atomic transfers           |
| `fraud-service`          | 8084 | Configurable fraud rules, risk scoring and alerts            |
| `notification-service`   | 8085 | Asynchronous simulated notifications                         |
| `reconciliation-service` | 8086 | Payment and ledger consistency verification                  |

Only the account and ledger services implement their responsibilities so far. The
frontend will use port 5173.

## Technology stack

**In use:**

| Area           | Technologies                                                            |
| -------------- | ----------------------------------------------------------------------- |
| Backend        | Java 21, Spring Boot 4.2.1, Spring Data JPA, Flyway, Springdoc OpenAPI  |
| Gateway        | Spring Cloud Gateway (Spring Cloud 2026.0.1)                            |
| Infrastructure | PostgreSQL 18, Docker Compose                                           |
| Testing        | JUnit, Mockito, Testcontainers, WireMock                                |
| Build          | Maven 3.10.3 through the Maven Wrapper                                  |

**Planned:**

| Area           | Technologies                                                          |
| -------------- | --------------------------------------------------------------------- |
| Backend        | Spring Kafka, Resilience4j                                            |
| Infrastructure | Apache Kafka (KRaft), Redis                                           |
| Frontend       | React, TypeScript, Vite, Tailwind CSS, shadcn/ui, TanStack Query      |
| Testing        | REST Assured, k6, Playwright                                          |
| Observability  | Micrometer, Prometheus, Grafana, OpenTelemetry, Zipkin                |
| Delivery       | GitHub Actions, AWS                                                   |

## Getting started

### Prerequisites

- JDK 21 or later. The build always targets Java 21.
- Docker with Docker Compose, for PostgreSQL and the integration tests.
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
missing and keeps every existing line.

If port 5432 is already in use, change `POSTGRES_PORT` in `.env`.

### 2. Start PostgreSQL

```bash
./scripts/provision-databases.sh
```

This starts PostgreSQL and creates any service database that is missing. It is safe to
repeat, and it also upgrades an installation from an earlier phase without losing data.
Afterwards, `docker compose up -d --wait` is enough to start PostgreSQL.

PostgreSQL accepts connections from this machine only. Its data is kept in a
Docker volume. `docker compose stop` and `docker compose down` both preserve the
data, but `docker compose down -v` **permanently deletes it**.

### 3. Start the services

Spring Boot does not read `.env` itself, so load it into the shell first. Start the
account service:

```bash
set -a; source .env; set +a
./mvnw -pl services/account-service spring-boot:run
```

Then start the ledger service in a second terminal:

```bash
set -a; source .env; set +a
./mvnw -pl services/ledger-service spring-boot:run
```

Flyway creates or updates each service's tables during startup. In a third terminal:

```bash
curl http://localhost:8081/actuator/health
curl http://localhost:8083/actuator/health
```

| Service | Swagger UI                              | API guide                                |
| ------- | --------------------------------------- | ---------------------------------------- |
| Account | <http://localhost:8081/swagger-ui.html> | [Examples](docs/api/account-service.md)  |
| Ledger  | <http://localhost:8083/swagger-ui.html> | [Examples](docs/api/ledger-service.md)   |

The [ledger guide](docs/api/ledger-service.md#try-it) walks through a deposit, a
transfer and a reversal.

### Run another service

The other services need no database or configuration:

```bash
./mvnw -pl services/payment-service spring-boot:run
```

### Build and test

```bash
./mvnw clean verify
```

Docker must be running. The integration tests start their own temporary PostgreSQL
containers and never use the local development databases.

| Command                                                     | Runs                                 |
| ----------------------------------------------------------- | ------------------------------------ |
| `./mvnw clean verify`                                       | Every test in every service          |
| `./mvnw -pl services/ledger-service verify`                 | All tests of one service             |
| `./mvnw -pl services/ledger-service test`                   | Unit tests of one service            |

### Troubleshooting

| Symptom                                       | Likely cause and fix                                                        |
| --------------------------------------------- | --------------------------------------------------------------------------- |
| `password authentication failed` at startup   | `.env` was not loaded into this shell. Repeat step 3.                       |
| `password authentication failed` for the ledger service only | Its database does not exist yet. Repeat step 2.               |
| `503 ACCOUNT_SERVICE_UNAVAILABLE`             | The ledger service cannot reach the account service. Start it on port 8081. |
| `address already in use` from Docker          | Another program uses the port. Change `POSTGRES_PORT` in `.env`.            |
| `required variable ... is missing a value`    | `.env` does not exist. Repeat step 1.                                       |
| `NoClassDefFoundError` or missing test classes | An IDE rebuilt `target` during the build. Run the command again.            |

## Project structure

```text
pay-engine/
├── docs/
│   ├── adr/            Architecture decision records
│   ├── api/            API guides
│   ├── architecture/   System and service documentation
│   └── database/       Database documentation
├── infrastructure/     Database initialization scripts
├── scripts/            Local setup and database provisioning
├── services/           One Maven module per service
├── docker-compose.yml  Local PostgreSQL
├── .env.example        Supported environment variables
├── mvnw, mvnw.cmd      Maven Wrapper
└── pom.xml             Parent project and dependency versions
```

## Roadmap

| Phase | Scope                                               | Status   |
| ----- | --------------------------------------------------- | -------- |
| 1     | Project architecture and scaffolding                | Complete |
| 2     | PostgreSQL and account service                      | Complete |
| 3     | Double-entry ledger service                         | Complete |
| 4     | Payment service and idempotency                     | Planned  |
| 5     | Kafka, transactional outbox and notifications       | Planned  |
| 6     | Fraud detection engine                              | Planned  |
| 7     | Failure recovery and reconciliation                 | Planned  |
| 8     | API gateway, Redis and rate limiting                | Planned  |
| 9     | React financial dashboard                           | Planned  |
| 10    | Interactive Simulation Lab                          | Planned  |
| 11    | Monitoring, tracing and performance testing         | Planned  |
| 12    | CI/CD, deployment and final documentation           | Planned  |
