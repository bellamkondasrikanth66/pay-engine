# PayEngine

PayEngine is an event-driven distributed payment processing platform that
simulates financial transactions using virtual money.

It is a personal engineering project. It handles no real money and connects to
no banks or external payment gateways.

## Implementation status

**Phase 1, the project foundation, is implemented.** The services start and
report their health. They contain no business functionality yet.

| Area                                                       | Status      |
| ---------------------------------------------------------- | ----------- |
| Maven multi-module build and wrapper                       | Implemented |
| Seven runnable Spring Boot services with health endpoints  | Implemented |
| Application context tests                                  | Implemented |
| Gateway routing, rate limiting and correlation IDs         | Planned     |
| Accounts, payments, refunds and ledger                     | Planned     |
| Fraud checks, notifications and reconciliation             | Planned     |
| PostgreSQL, Kafka and Redis                                | Planned     |
| Web frontend                                               | Planned     |
| Metrics, tracing and dashboards                            | Planned     |
| CI pipeline and cloud deployment                           | Planned     |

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

The diagram shows the planned system. Today only the service processes exist,
with no connections between them.

```mermaid
flowchart TB
    UI["Web frontend"] --> GW["api-gateway"]

    GW --> ACC["account-service"]
    GW --> PAY["payment-service"]
    GW --> LED["ledger-service"]

    PAY -->|"validate accounts"| ACC
    PAY -->|"assess risk"| FRA["fraud-service"]
    PAY -->|"post transfer"| LED

    PAY -.->|"payment events"| K[["Apache Kafka"]]
    LED -.->|"ledger events"| K
    K -.-> NOT["notification-service"]
    K -.-> REC["reconciliation-service"]
```

Solid arrows are synchronous HTTP calls and dotted arrows are asynchronous
events. Each service that stores data will own a separate PostgreSQL database.

Further reading:

- [System overview](docs/architecture/system-overview.md)
- [Service boundaries](docs/architecture/service-boundaries.md)
- [ADR 001: Microservices architecture](docs/adr/001-microservices-architecture.md)
- [ADR 002: Ledger as the financial source of truth](docs/adr/002-ledger-as-financial-source-of-truth.md)

## Services

| Service                  | Port | Planned responsibility                                       |
| ------------------------ | ---- | ------------------------------------------------------------ |
| `api-gateway`            | 8080 | Request routing, rate limiting and correlation IDs           |
| `account-service`        | 8081 | Customer profiles, account metadata and account status       |
| `payment-service`        | 8082 | Payment orchestration, idempotency, lifecycle and refunds    |
| `ledger-service`         | 8083 | Balances, double-entry ledger and atomic transfers           |
| `fraud-service`          | 8084 | Configurable fraud rules, risk scoring and alerts            |
| `notification-service`   | 8085 | Asynchronous simulated notifications                         |
| `reconciliation-service` | 8086 | Payment and ledger consistency verification                  |

The frontend will use port 5173.

## Technology stack

**In use:** Java 21, Spring Boot 4.2.1, Spring Cloud Gateway (Spring Cloud
2026.0.1), Spring Boot Actuator, JUnit and Maven 3.10.3 through the Maven
Wrapper.

**Planned:**

| Area           | Technologies                                                          |
| -------------- | --------------------------------------------------------------------- |
| Backend        | Spring Data JPA, Spring Kafka, Resilience4j, Flyway, Springdoc OpenAPI |
| Infrastructure | PostgreSQL, Apache Kafka (KRaft), Redis, Docker Compose               |
| Frontend       | React, TypeScript, Vite, Tailwind CSS, shadcn/ui, TanStack Query      |
| Testing        | Testcontainers, REST Assured, WireMock, k6, Playwright                |
| Observability  | Micrometer, Prometheus, Grafana, OpenTelemetry, Zipkin                |
| Delivery       | GitHub Actions, AWS                                                   |

## Getting started

### Prerequisites

- JDK 21 or later. The build always targets Java 21.
- Git.

Maven is not required because the wrapper downloads it. No database, broker or
cache is needed in this phase.

### Build and test

```bash
./mvnw clean verify
```

On Windows, use `mvnw.cmd` instead of `./mvnw`.

### Run a service

```bash
./mvnw -pl services/account-service spring-boot:run
```

Or run the packaged application after a build:

```bash
java -jar services/account-service/target/account-service-0.1.0-SNAPSHOT.jar
```

Then check its health from another terminal:

```bash
curl http://localhost:8081/actuator/health
```

A running service responds with `"status":"UP"`. It can briefly report `DOWN`
while it is still starting.

### Configuration

Each port can be changed with an environment variable:

```bash
ACCOUNT_SERVICE_PORT=9081 ./mvnw -pl services/account-service spring-boot:run
```

[.env.example](.env.example) lists every variable. The services do not read
`.env` files themselves, so export the values into your shell first:

```bash
cp .env.example .env
set -a; source .env; set +a
```

## Project structure

```text
pay-engine/
├── docs/
│   ├── adr/            Architecture decision records
│   └── architecture/   System and service documentation
├── services/           One Maven module per service
├── .env.example        Supported environment variables
├── mvnw, mvnw.cmd      Maven Wrapper
└── pom.xml             Parent project and dependency versions
```

## Roadmap

| Phase | Scope                                                                | Status   |
| ----- | -------------------------------------------------------------------- | -------- |
| 1     | Project foundation and architecture documentation                    | Complete |
| 2     | Local PostgreSQL with Docker Compose, and account management         | Planned  |
| 3     | Double-entry ledger, balances and atomic transfers                   | Planned  |
| 4     | Payment orchestration, idempotency and refunds                       | Planned  |
| 5     | Kafka, transactional outbox and notifications                        | Planned  |
| 6     | Fraud rules and risk scoring                                         | Planned  |
| 7     | Reconciliation                                                       | Planned  |
| 8     | Gateway routing, rate limiting, authentication and resilience        | Planned  |
| 9     | Metrics, tracing and dashboards                                      | Planned  |
| 10    | Web frontend                                                         | Planned  |
| 11    | CI pipeline, end-to-end tests and load tests                         | Planned  |
| 12    | AWS deployment                                                       | Planned  |

The order and scope of later phases may change as the project develops.
