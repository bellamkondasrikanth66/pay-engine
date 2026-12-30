# PayEngine

PayEngine is an event-driven distributed payment processing platform that
simulates financial transactions using virtual money.

It is a personal engineering project. It handles no real money and connects to
no banks or external payment gateways.

## Implementation status

**Phases 1 to 6 are implemented.** The account service manages customers and
accounts, the ledger service holds their balances in a double-entry ledger, and the
payment service pays and refunds by coordinating the two. The fraud service assesses every
payment with configurable demonstration rules before any money moves. The payment and ledger
services announce what happened in Apache Kafka, and the notification service turns payment
events into simulated notifications. The API gateway and the reconciliation service start and
report their health but contain no business functionality yet.

| Area                                                      | Status      |
| --------------------------------------------------------- | ----------- |
| Maven multi-module build and seven runnable services      | Implemented |
| Local PostgreSQL with Docker Compose                      | Implemented |
| Customer creation and retrieval                           | Implemented |
| Account creation, retrieval, search, freeze and reactivate | Implemented |
| OpenAPI documentation for these five services             | Implemented |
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
| Approving or rejecting held payments                      | Planned     |
| Reconciliation                                            | Planned     |
| Gateway routing and rate limiting                         | Planned     |
| Financial dashboard and Simulation Lab                    | Planned     |
| Dashboards, tracing, CI/CD and deployment                 | Planned     |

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

The first five are implemented for the services that exist today. Complete tracing is a
goal for a later phase.

## Architecture

Parts with a dashed border are planned. Everything else exists.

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
    K -.->|"payment events"| NOT["notification-service"]
    K -.->|"payment events"| FRA
    K -.-> REC["reconciliation-service"]

    classDef planned stroke-dasharray: 5 5
    class UI,GW,REC planned
```

Solid arrows are synchronous HTTP calls and dotted arrows are asynchronous
events. Each service that stores data owns a separate PostgreSQL database.
Events are written to an outbox in the same transaction as the change they describe,
so an outage of Kafka never stops or loses a payment. Until the gateway exists, clients
call the services directly. The gateway will expose ledger data for reading only.

Further reading:

- [System overview](docs/architecture/system-overview.md)
- [Service boundaries](docs/architecture/service-boundaries.md)
- [Double-entry accounting](docs/architecture/double-entry-accounting.md)
- [Financial transaction flow](docs/architecture/financial-transaction-flow.md)
- [Payment orchestration](docs/architecture/payment-orchestration.md)
- [Payment recovery](docs/architecture/payment-recovery.md)
- [Fraud detection engine](docs/architecture/fraud-detection-engine.md)
- [Risk scoring](docs/architecture/risk-scoring.md)
- [Event-driven architecture](docs/architecture/event-driven-architecture.md)
- [Transactional outbox](docs/architecture/transactional-outbox.md)
- [Kafka event contracts](docs/architecture/kafka-event-contracts.md)
- [Event delivery guarantees](docs/architecture/event-delivery-guarantees.md)
- [Account service API](docs/api/account-service.md)
- [Ledger service API](docs/api/ledger-service.md)
- [Payment service API](docs/api/payment-service.md)
- [Notification service API](docs/api/notification-service.md)
- [Fraud service API](docs/api/fraud-service.md)
- [Account service database](docs/database/account-service.md)
- [Ledger service database](docs/database/ledger-service.md)
- [Payment service database](docs/database/payment-service.md)
- [Notification service database](docs/database/notification-service.md)
- [Fraud service database](docs/database/fraud-service.md)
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

The gateway and the reconciliation service do not implement their responsibilities yet. All
others do. The frontend will use port 5173.

## Technology stack

**In use:**

| Area           | Technologies                                                            |
| -------------- | ----------------------------------------------------------------------- |
| Backend        | Java 21, Spring Boot 4.2.1, Spring Data JPA, Spring Kafka, Flyway, Springdoc OpenAPI |
| Gateway        | Spring Cloud Gateway (Spring Cloud 2026.0.1)                            |
| Infrastructure | PostgreSQL 18, Apache Kafka 4.4 in KRaft mode, Docker Compose           |
| Testing        | JUnit, Mockito, Testcontainers, WireMock, JSON Schema validation        |
| Metrics        | Spring Boot Actuator, Micrometer                                        |
| Build          | Maven 3.10.3 through the Maven Wrapper                                  |

**Planned:**

| Area           | Technologies                                                          |
| -------------- | --------------------------------------------------------------------- |
| Backend        | Resilience4j                                                          |
| Infrastructure | Redis                                                                 |
| Frontend       | React, TypeScript, Vite, Tailwind CSS, shadcn/ui, TanStack Query      |
| Testing        | REST Assured, k6, Playwright                                          |
| Observability  | Prometheus, Grafana, OpenTelemetry, Zipkin                |
| Delivery       | GitHub Actions, AWS                                                   |

## Getting started

### Prerequisites

- JDK 21 or later. The build always targets Java 21.
- Docker with Docker Compose, for PostgreSQL, Kafka and the integration tests.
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

If port 5432 is already in use, change `POSTGRES_PORT` in `.env`. For Kafka's port 9092,
change both `KAFKA_PORT` and `KAFKA_BOOTSTRAP_SERVERS`.

### 2. Start PostgreSQL and Kafka

```bash
./scripts/provision-databases.sh
./scripts/provision-kafka.sh
```

The scripts start both and create any database or topic that is missing. They are safe to
repeat, and they also upgrade an installation from an earlier phase without losing data.
Afterwards, `docker compose up -d --wait` is enough to start both.

PostgreSQL and Kafka accept connections from this machine only. Their data is kept in
Docker volumes. `docker compose stop` and `docker compose down` both preserve the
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
./mvnw -pl services/fraud-service spring-boot:run
```

And the notification service in a fifth:

```bash
set -a; source .env; set +a
./mvnw -pl services/notification-service spring-boot:run
```

`-am` also builds the shared outbox library, which the ledger and payment services need.
Flyway creates or updates each service's tables during startup. In another terminal:

```bash
curl http://localhost:8081/actuator/health
curl http://localhost:8082/actuator/health
curl http://localhost:8083/actuator/health
curl http://localhost:8084/actuator/health
curl http://localhost:8085/actuator/health
```

| Service | Swagger UI                              | API guide                                |
| ------- | --------------------------------------- | ---------------------------------------- |
| Account | <http://localhost:8081/swagger-ui.html> | [Examples](docs/api/account-service.md)  |
| Payment | <http://localhost:8082/swagger-ui.html> | [Examples](docs/api/payment-service.md)  |
| Ledger  | <http://localhost:8083/swagger-ui.html> | [Examples](docs/api/ledger-service.md)   |
| Fraud   | <http://localhost:8084/swagger-ui.html> | [Examples](docs/api/fraud-service.md)    |
| Notification | <http://localhost:8085/swagger-ui.html> | [Examples](docs/api/notification-service.md) |

The [payment guide](docs/api/payment-service.md#try-it) walks through a complete payment
and refund. The [fraud guide](docs/api/fraud-service.md#try-it) holds and blocks payments, and
the [notification guide](docs/api/notification-service.md#try-it) shows what the customers are
told. To see recovery at work, stop the ledger service, make a payment and
start the ledger service again. To see the outbox at work, do the same with Kafka:

```bash
docker compose stop kafka
docker compose start kafka
```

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

### Run another service

The other services need no database or configuration:

```bash
./mvnw -pl services/api-gateway spring-boot:run
```

### Build and test

```bash
./mvnw clean verify
```

Docker must be running. The integration tests start their own temporary PostgreSQL and
Kafka containers and never use the local development databases or topics.

| Command                                                     | Runs                                 |
| ----------------------------------------------------------- | ------------------------------------ |
| `./mvnw clean verify`                                       | Every test in every service          |
| `./mvnw -pl services/payment-service -am verify`            | All tests of one service and the shared library |
| `./mvnw -pl services/payment-service -am test`              | The unit tests only                  |
| `./mvnw -pl services/notification-service verify`           | All tests of a service that does not use the library |

The payment service's integration tests replace the account, fraud and ledger services with
local stubs, which can lose responses, refuse connections and answer slowly. They also
cover crashes, restarts and several service instances sharing one database. Tests of events
use a real broker, which they pause and make refuse messages.

### Troubleshooting

| Symptom                                       | Likely cause and fix                                                        |
| --------------------------------------------- | --------------------------------------------------------------------------- |
| `password authentication failed` at startup   | `.env` was not loaded into this shell. Repeat step 3.                       |
| `password authentication failed` for one service only | Its database does not exist yet. Repeat step 2.                     |
| A payment stays in `FRAUD_REVIEW`             | It is held on purpose. Releasing held payments is [not possible yet](docs/architecture/fraud-detection-engine.md#held-payments). |
| `405` when changing a fraud rule              | The fraud service runs without the [`local` profile](docs/api/fraud-service.md#change-a-rule). |
| `503 ACCOUNT_SERVICE_UNAVAILABLE`             | The account service cannot be reached. Start it on port 8081.               |
| A payment stays in `RETRY_SCHEDULED`          | The account, fraud or ledger service cannot be reached. Start it and wait.         |
| `Could not find artifact ... transactional-outbox` | Add `-am` to the Maven command.                                        |
| Payments succeed but no notifications appear  | Kafka or the notification service is not running. Start it and wait.        |
| `UNKNOWN_TOPIC_OR_PARTITION` in a log         | The topics do not exist yet. Run `./scripts/provision-kafka.sh`.            |
| Notifications are missing for one payment     | [Look for a dead letter](docs/architecture/event-delivery-guarantees.md#replaying-a-dead-letter). |
| `address already in use` from Docker          | Another program uses the port. Change `POSTGRES_PORT` or `KAFKA_PORT` in `.env`. |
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
│   └── database/       Database documentation
├── infrastructure/     Database and topic initialization scripts
├── libs/               Shared technical code: the transactional outbox
├── scripts/            Local setup, provisioning and dead-letter replay
├── services/           One Maven module per service
├── docker-compose.yml  Local PostgreSQL and Kafka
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
| 4     | Payment service and idempotency                     | Complete |
| 5     | Kafka, transactional outbox and notifications       | Complete |
| 6     | Fraud detection engine                              | Complete |
| 7     | Failure recovery and reconciliation                 | Planned  |
| 8     | API gateway, Redis and rate limiting                | Planned  |
| 9     | React financial dashboard                           | Planned  |
| 10    | Interactive Simulation Lab                          | Planned  |
| 11    | Monitoring, tracing and performance testing         | Planned  |
| 12    | CI/CD, deployment and final documentation           | Planned  |
