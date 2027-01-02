# Local development

How to run, change and test the source code. To only use PayEngine, open the
[live demo](https://payengine.srikanthbellamkonda.com) or start [the containers](deployment/quick-start.md), which need
neither Java nor Node.js. Both ways can exist next to each other, because they share
[nothing](deployment/overview.md#containers-or-development).

## Prerequisites

- JDK 21 or later. The build always targets Java 21.
- Docker with Docker Compose, for PostgreSQL, Kafka, Redis and the integration tests.
- Node.js 22.22.2 or later, for the frontend.
- Git.

Maven is not required because the wrapper downloads it. Run every command from
the repository root. On Windows, use `mvnw.cmd` instead of `./mvnw`, and a Unix
shell such as Git Bash for the setup scripts.

## 1. Create the local configuration

```bash
./scripts/init-env.sh
```

This creates `.env` from [.env.example](../.env.example) with random passwords. Git
ignores the file. If it already exists, the script adds only the settings that are
missing and keeps every existing line. Run it again after an update, because the services do not start without
their secrets.

These settings are for development on this computer. A server needs
[different ones](architecture/security.md#development-and-deployment).

If port 5432 is already in use, change `POSTGRES_PORT` in `.env`. For Kafka's port 9092,
change both `KAFKA_PORT` and `KAFKA_BOOTSTRAP_SERVERS`. If you already run a Redis of your own on
port 6379, change `REDIS_PORT`.

## 2. Start PostgreSQL, Kafka and Redis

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

## 3. Start the services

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
[Internal services stay private](architecture/api-gateway.md#internal-services-stay-private) first.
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
| Account | <http://localhost:8081/swagger-ui.html> | [Examples](api/account-service.md)  |
| Payment | <http://localhost:8082/swagger-ui.html> | [Examples](api/payment-service.md)  |
| Ledger  | <http://localhost:8083/swagger-ui.html> | [Examples](api/ledger-service.md)   |
| Fraud   | <http://localhost:8084/swagger-ui.html> | [Examples](api/fraud-service.md)    |
| Notification | <http://localhost:8085/swagger-ui.html> | [Examples](api/notification-service.md) |
| Reconciliation | <http://localhost:8086/swagger-ui.html> | [Examples](api/reconciliation-service.md) |

The gateway offers the approved endpoints of all services at <http://localhost:8080>. Its
[API guide](api/api-gateway.md) lists them, and the [frontend guide](api/frontend-integration.md#pay)
pays through it. The guides of the services call them directly.

## 4. Start the frontend

In another terminal:

```bash
cd frontend
npm ci
npm run dev
```

Open <http://localhost:5173> and choose:

- **Launch Interactive Demo** prepares a workspace with customers, money and payments. It needs all seven services
  and takes some seconds. Then open **Simulation Lab** in the navigation and
  [run a scenario](architecture/simulation-lab.md#run-a-scenario).
- **Open it**, below the button, opens the development workspace. This link appears only on your own computer, with
  `LOCAL_DEVELOPMENT_ACCESS=true`. Everything that you create there stays.

The development workspace is empty at first. If you want synthetic customers, money and payments there, read what the
[demo data](frontend/demo-data.md) contains and then run
`./scripts/seed-demo-data.sh --apply`. It writes into the databases of the running services, and
financial records cannot be deleted again.

## Stop everything

End the frontend and each service with `Ctrl+C` in its terminal. Payments and events that are unfinished continue after
the next start. Then stop the containers:

```bash
./scripts/observability.sh stop    # only if the monitoring was started
docker compose stop                # keeps all data
```

## Try the services

The [payment guide](api/payment-service.md#try-it) walks through a complete payment and refund. The [fraud
guide](api/fraud-service.md#try-it) holds and blocks payments, and the [notification
guide](api/notification-service.md#try-it) shows what the customers are told. The [review
guide](api/operator-review.md#try-it) approves a held payment, and the [reconciliation
guide](api/reconciliation-service.md#try-it) investigates a difference. To see recovery at work, stop the ledger
service, make a payment and start the ledger service again. To see the outbox at work, do the same with Kafka:

```bash
docker compose stop kafka
docker compose start kafka
```

## Monitoring

Optional, in containers of their own:

```bash
./scripts/observability.sh start        # Prometheus, Alertmanager and Grafana
./scripts/observability.sh start full   # also traces and logs
```

Open Grafana at <http://localhost:3000>. The login is `GRAFANA_USER` and `GRAFANA_PASSWORD` in `.env`. For traces and
logs, start the services with `SPRING_PROFILES_ACTIVE=observability`. See
[Observability](observability/overview.md).

## Use less memory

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

## Build and test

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

The frontend has [tests of its own](frontend/testing.md):

| Command                                                     | Runs                                 |
| ----------------------------------------------------------- | ------------------------------------ |
| `npm test`, in `frontend/`                                  | Unit and component tests             |
| `npm run e2e`, in `frontend/`                               | Browser tests without a backend      |
| `./scripts/test-frontend-with-services.sh`                  | Browser tests with all services, in a temporary environment |

The [tests of the containers](deployment/testing.md) start a deployment of their own and break its parts:

| Command                                                     | Runs                                 |
| ----------------------------------------------------------- | ------------------------------------ |
| `./scripts/test-deployment.sh configuration`                | Settings, networks, secrets and private files, without starting anything |
| `./scripts/test-deployment.sh scenarios`                    | The application in containers, with failures |
| `./scripts/test-deployment.sh monitoring`                   | Metrics, dashboards, and alerts that are sent and resolved |
| `./scripts/test-deployment.sh releases`                     | Updates, failed updates, rollback, backup and restoration |

The [performance tests](performance/methodology.md) are not part of any build. They start a second, isolated
PayEngine with its own databases.

### Tests never touch the development data

This holds for Maven, for a single test in an IDE and for a shell in which `.env` is loaded:

- Applications in tests ignore inherited environment variables.
- A database, broker, Redis or service that a test does not name gets the address
  `test-must-name-this-dependency.invalid` instead of the default on `localhost`.
- This also applies to further instances that a test starts or restarts.

In an IDE, import the whole project so that `libs/test-isolation` is on the test classpath. No run
configuration or variable is needed. See
[ADR 020](adr/020-integration-test-isolation.md).

## Troubleshooting

| Symptom                                       | Likely cause and fix                                                        |
| --------------------------------------------- | --------------------------------------------------------------------------- |
| `password authentication failed` at startup   | `.env` was not loaded into this shell. Repeat step 3.                       |
| `password authentication failed` for one service only | Its database does not exist yet. Repeat step 2.                     |
| `503 RATE_LIMITER_UNAVAILABLE`                | The gateway cannot use Redis. Start it, and load `.env` before the gateway. |
| `503 SERVICE_UNAVAILABLE` from the gateway    | The service behind this endpoint does not run. After its start, wait up to 10 seconds. |
| `404 ENDPOINT_NOT_AVAILABLE`                  | The endpoint is not [approved](api/api-gateway.md#approved-endpoints) for clients, or an ID is not a UUID. |
| `429 RATE_LIMIT_EXCEEDED`                     | Wait for the seconds in `Retry-After`.                                      |
| `Unable to load ...MacOSDnsServerAddressStreamProvider` in the gateway's log | Harmless. The gateway uses the name resolution of the operating system instead. |
| Grafana shows no data at all                  | `METRICS_TOKEN` was added after the services were started. Load `.env` and start them again. |
| No traces or logs in Grafana                  | The services run without `SPRING_PROFILES_ACTIVE=observability`, or only the profile `monitoring` was started. |
| `401 SESSION_REQUIRED` with `curl`            | Add the header `X-Development-Access: true`, or [launch a demo](api/demo-sessions.md#try-it). |
| `503 SESSION_STORE_UNAVAILABLE`               | As for `RATE_LIMITER_UNAVAILABLE`. After an update, recreate Redis as in step 2. |
| `503 DEMO_CAPACITY_REACHED`                   | All demo workspaces are in use. They end after 30 minutes without activity. |
| "Preparing your sandbox" ends with a failure  | One of the seven services does not run. Start it and choose "Try again".    |
| `The secret of ... must be a random value` at startup | `.env` is from an earlier phase. Repeat step 1 and load it again.   |
| `psql` shows empty tables                     | [Name a workspace](database/workspaces.md#look-into-a-database).       |
| `403` for a web page                          | Its address is not in `GATEWAY_ALLOWED_ORIGINS`.                            |
| The frontend says that the API gateway cannot be reached | The gateway does not run, or the page was not opened as `http://localhost:5173`. |
| "Opening wallet" stays at a new account       | The ledger service cannot be reached. Start it and wait up to 5 minutes. After 10 minutes, the page says "No wallet" instead. |
| "No wallet" at an account                      | As above, or it is older than the automatic wallets. Then [create one](api/ledger-service.md#create-their-ledger-wallets). |
| A payment stays in `FRAUD_REVIEW`             | It is held on purpose. An operator can [decide about it](api/operator-review.md). |
| `403 OPERATOR_MODE_DISABLED`                  | Operator functions are off. [Enable them](api/operator-review.md#enable-operator-mode). |
| `payengine.operator.password must be ...` at startup | Operator mode is on without a strong password. Run `./scripts/init-env.sh`. |
| A reconciliation run is `PARTIAL`             | A service was unavailable for too long. Start it. The next run covers the same period again. |
| `405` when changing a fraud rule              | The fraud service runs without the [`local` profile](api/fraud-service.md#change-a-rule). |
| `503 ACCOUNT_SERVICE_UNAVAILABLE`             | The account service cannot be reached. Start it on port 8081.               |
| A payment stays in `RETRY_SCHEDULED`          | The account, fraud or ledger service cannot be reached. Start it and wait.         |
| `Could not find artifact com.payengine:...`   | Add `-am` to the Maven command.                                             |
| `test-must-name-this-dependency.invalid` in a test | The test starts an application without naming its container. Pass its address to the application. |
| Payments succeed but no notifications appear  | Kafka or the notification service is not running. Start it and wait.        |
| `UNKNOWN_TOPIC_OR_PARTITION` in a log         | The topics do not exist yet. Run `./scripts/provision-kafka.sh`.            |
| Notifications are missing for one payment     | [Look for a dead letter](architecture/event-delivery-guarantees.md#replaying-a-dead-letter). |
| `address already in use` from Docker          | Another program uses the port. Change `POSTGRES_PORT`, `KAFKA_PORT` or `REDIS_PORT` in `.env`. |
| `required variable ... is missing a value`    | `.env` is missing or from an earlier phase. Repeat step 1.                  |
| `NoClassDefFoundError` or missing test classes | An IDE rebuilt `target` during the build. Run the command again.            |
