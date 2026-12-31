# Running on a small server

PayEngine should later fit on an inexpensive server that it shares with other projects. There is no deployment
configuration yet, and the [conditions for a public deployment](api-gateway.md#before-a-public-deployment) come
first. This page collects what the services already do for it, and what was measured.

## What it needs

Measured on December 31, 2026 on a computer with macOS, while the [tests with real services](../frontend/testing.md#tests-with-real-services)
created the demo data and used every page. That is light use by one person and not a load test. Linux counts
memory differently, so measure again on the server.

| Part                             | Highest memory seen  | Limit                       |
| -------------------------------- | -------------------: | --------------------------- |
| Each of the seven Java processes |        141 to 226 MB | Heap of 180 MB              |
| PostgreSQL with six databases    |               149 MB | None                        |
| Kafka                            |               605 MB | 768 MB, heap of 256 MB      |
| Redis                            |                24 MB | 64 MB                       |

The Java processes ran with these options, which prefer little memory to speed:

```bash
java -Xmx180m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -jar services/payment-service/target/payment-service-0.1.0-SNAPSHOT.jar
```

## What keeps it small

- **Database connections:** each service keeps one idle connection and opens more under load, up to 10, or 5 for
  reconciliation. All six together had at most 14 connections during the measurement. Before, each pool was always
  full, which makes 55, and PostgreSQL starts a process for each one.
- **The frontend is a set of static files.** Any web server can deliver it. Node.js is only needed to build it.
- **Pages in the background ask for nothing.** Figures refresh only while the page is visible.
- **Parts can stay off.** Payments work without Kafka, the notification service and the reconciliation service. Events
  wait in the database until they run. See [Use less memory](../../README.md#use-less-memory).

## Sharing the server

- Only a reverse proxy should be public. It delivers the frontend and passes `/api` to the gateway. Everything else
  [stays private](api-gateway.md#internal-services-stay-private).
- Every port and address is a [setting](../../.env.example), so nothing has to collide with another project.
- Docker Compose puts containers and volumes under the project name `payengine`.
- One PostgreSQL server can hold the databases of several projects. Each service has a login of its own that
  only reaches its own database.
- Behind a proxy on the same server, all clients seem to have the same address and
  [share one quota](distributed-rate-limiting.md#who-is-a-client). This has to be solved first.
- Set a memory limit for every container and a small swap file, so that one project cannot stop the others.
