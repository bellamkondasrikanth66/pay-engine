# PayEngine

PayEngine is an event-driven distributed payment processing platform that
simulates financial transactions using virtual money.

It is a personal engineering project. It handles no real money and connects to
no banks or external payment gateways.

## Implementation status

**Phases 1 and 2 are implemented.** The account service manages customers and
accounts in PostgreSQL. The other six services start and report their health but
contain no business functionality yet.

| Area                                                      | Status      |
| --------------------------------------------------------- | ----------- |
| Maven multi-module build and seven runnable services      | Implemented |
| Local PostgreSQL with Docker Compose                      | Implemented |
| Customer creation and retrieval                           | Implemented |
| Account creation, retrieval, search, freeze and reactivate | Implemented |
| OpenAPI documentation for the account service             | Implemented |
| Balances, ledger and transfers                            | Planned     |
| Payments, refunds and idempotency                         | Planned     |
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

These are design goals for the phases below, not current capabilities.

## Target architecture

The diagram shows the planned system. Today only the account service and its
database are in use, and the services do not call each other yet.

```mermaid
flowchart TB
    UI["Web frontend"] --> GW["api-gateway"]

    GW --> ACC["account-service"]
    GW --> PAY["payment-service"]
    GW -->|"read only"| LED["ledger-service"]

    PAY -->|"validate accounts"| ACC
    PAY -->|"assess risk"| FRA["fraud-service"]
    PAY -->|"post transfer"| LED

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
- [Account service API](docs/api/account-service.md)
- [Account service database](docs/database/account-service.md)
- [ADR 001: Microservices architecture](docs/adr/001-microservices-architecture.md)
- [ADR 002: Ledger as the financial source of truth](docs/adr/002-ledger-as-financial-source-of-truth.md)
- [ADR 003: Service database ownership](docs/adr/003-service-database-ownership.md)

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

Only the account service implements its responsibility so far. The frontend will
use port 5173.

## Technology stack

**In use:**

| Area           | Technologies                                                            |
| -------------- | ----------------------------------------------------------------------- |
| Backend        | Java 21, Spring Boot 4.2.1, Spring Data JPA, Flyway, Springdoc OpenAPI  |
| Gateway        | Spring Cloud Gateway (Spring Cloud 2026.0.1)                            |
| Infrastructure | PostgreSQL 18, Docker Compose                                           |
| Testing        | JUnit, Mockito, Testcontainers                                          |
| Build          | Maven 3.10.3 through the Maven Wrapper                                  |

**Planned:**

| Area           | Technologies                                                          |
| -------------- | --------------------------------------------------------------------- |
| Backend        | Spring Kafka, Resilience4j                                            |
| Infrastructure | Apache Kafka (KRaft), Redis                                           |
| Frontend       | React, TypeScript, Vite, Tailwind CSS, shadcn/ui, TanStack Query      |
| Testing        | REST Assured, WireMock, k6, Playwright                                |
| Observability  | Micrometer, Prometheus, Grafana, OpenTelemetry, Zipkin                |
| Delivery       | GitHub Actions, AWS                                                   |

## Getting started

### Prerequisites

- JDK 21 or later. The build always targets Java 21.
- Docker with Docker Compose, for PostgreSQL and the integration tests.
- Git.

Maven is not required because the wrapper downloads it. Run every command from
the repository root. On Windows, use `mvnw.cmd` instead of `./mvnw`, and a Unix
shell such as Git Bash for the setup script.

### 1. Create the local configuration

```bash
./scripts/init-env.sh
```

This creates `.env` from [.env.example](.env.example) with random passwords. Git
ignores the file, and running the script again never overwrites it.

If port 5432 is already in use, change `POSTGRES_PORT` in `.env`.

### 2. Start PostgreSQL

```bash
docker compose up -d --wait
docker compose ps
```

PostgreSQL accepts connections from this machine only. Its data is kept in a
Docker volume. `docker compose stop` and `docker compose down` both preserve the
data, but `docker compose down -v` **permanently deletes it**.

### 3. Start the account service

Spring Boot does not read `.env` itself, so load it into the shell first:

```bash
set -a; source .env; set +a
./mvnw -pl services/account-service spring-boot:run
```

Flyway creates or updates the tables during startup. Then, in another terminal:

```bash
curl http://localhost:8081/actuator/health
```

| Page          | URL                                    |
| ------------- | -------------------------------------- |
| Swagger UI    | <http://localhost:8081/swagger-ui.html> |
| OpenAPI (JSON) | <http://localhost:8081/v3/api-docs>    |

The [API guide](docs/api/account-service.md) has examples for every endpoint.

### Run another service

The other services need no database or configuration:

```bash
./mvnw -pl services/ledger-service spring-boot:run
```

### Build and test

```bash
./mvnw clean verify
```

Docker must be running. The account service's integration tests start their own
temporary PostgreSQL container and never use the local development database.

| Command                                                     | Runs                                 |
| ----------------------------------------------------------- | ------------------------------------ |
| `./mvnw clean verify`                                       | Every test in every service          |
| `./mvnw -pl services/account-service verify`                | All account service tests            |
| `./mvnw -pl services/account-service test`                  | Account service unit tests only      |

### Troubleshooting

| Symptom                                       | Likely cause and fix                                                        |
| --------------------------------------------- | --------------------------------------------------------------------------- |
| `password authentication failed` at startup   | `.env` was not loaded into this shell. Repeat step 3.                       |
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
├── scripts/            Local setup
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
| 3     | Double-entry ledger service                         | Planned  |
| 4     | Payment service and idempotency                     | Planned  |
| 5     | Kafka, transactional outbox and notifications       | Planned  |
| 6     | Fraud detection engine                              | Planned  |
| 7     | Failure recovery and reconciliation                 | Planned  |
| 8     | API gateway, Redis and rate limiting                | Planned  |
| 9     | React financial dashboard                           | Planned  |
| 10    | Interactive Simulation Lab                          | Planned  |
| 11    | Monitoring, tracing and performance testing         | Planned  |
| 12    | CI/CD, deployment and final documentation           | Planned  |
