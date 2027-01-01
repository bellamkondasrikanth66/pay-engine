# Running on a small server

PayEngine should later fit on an inexpensive server that it shares with other projects. It is not on a server yet, and
the [conditions for that](security.md#before-a-public-deployment) come first. This page contains what was measured and
what it says about the size of a server.

**Newer measurements** of the whole application in containers are in
[Resources of the containers](../deployment/resources.md). Those with defined workloads, with monitoring and for more
server sizes are in [Benchmark results](../performance/benchmark-results.md) and
[Resource sizing](../observability/resource-sizing.md).

## Measurements

Measured on December 31, 2026 with a new installation on a computer with macOS, an ARM processor and 8 GB. Every visitor
launched a demo and then sent 25 requests within some seconds, 5 of them payments. All visitors did so at the same time.

| Visitors                              | 0        | 1        | 5        | 10       |
| ------------------------------------- | -------: | -------: | -------: | -------: |
| `api-gateway`                         | 177 MB   | 189 MB   | 196 MB   | 201 MB   |
| `account-service`                     | 251 MB   | 264 MB   | 272 MB   | 275 MB   |
| `payment-service`                     | 261 MB   | 297 MB   | 310 MB   | 314 MB   |
| `ledger-service`                      | 255 MB   | 291 MB   | 297 MB   | 306 MB   |
| `fraud-service`                       | 251 MB   | 273 MB   | 278 MB   | 282 MB   |
| `notification-service`                | 250 MB   | 264 MB   | 269 MB   | 272 MB   |
| `reconciliation-service`              | 294 MB   | 299 MB   | 302 MB   | 308 MB   |
| **All Java processes**                | 1,739 MB | 1,877 MB | 1,924 MB | 1,958 MB |
| PostgreSQL                            | 127 MB   | 141 MB   | 205 MB   | 272 MB   |
| Kafka                                 | 426 MB   | 524 MB   | 591 MB   | 591 MB   |
| Redis                                 | 15 MB    | 16 MB    | 16 MB    | 15 MB    |
| **Everything**                        | 2.3 GB   | 2.6 GB   | 2.7 GB   | 2.8 GB   |
| Time until a demo is ready            |          | 6 s      | 15 to 17 s | 9 to 12 s |
| Response time, median                 |          | 51 ms    | 175 ms   | 226 ms   |
| Response time, slowest 5 percent      |          | 178 ms   | 765 ms   | 1,023 ms |

- **The heap is not the process.** Each Java process may use 180 MB of heap and had at most 74 MB of objects in it at
  the end of a step. The rest is code, classes and threads. A smaller heap would therefore save little.
- **The computer was short of memory** during the measurement, because Docker and other programs used it as well. The
  times are what this computer needed, and not what a server will need. A single launch took 2 to 6 seconds.
- **3 of the 250 requests of the last step got `503 RATE_LIMITER_UNAVAILABLE`,** because Redis did not answer within
  half a second. The gateway did not process them, as intended. This did not happen again in
  [1,749 requests of the same kind](../performance/benchmark-results.md#answers-with-503-while-redis-was-slow).
- **The frontend** is a set of static files of 2.3 MB. Any web server can deliver it. Node.js is only needed to build
  it.

This was light use for some minutes and **not a load test**. Linux counts memory differently, so measure again on the
server.

### With simulations

Five visitors who used the [Simulation Lab](simulation-lab.md#measurements) at the same moment added about 35 MB to the
Java processes and 65 MB to PostgreSQL, and raised the connections from 24 to 39. Reads of another visitor took 59 ms
instead of 31 ms at the median. A run leaves about 110 KB in the databases until the workspace is removed.

### Storage

| What                                                   | Size    |
| ------------------------------------------------------ | ------: |
| All six databases of a new installation                | 50 MB   |
| One workspace with its samples and 5 more payments     | 0.6 MB  |
| One workspace with the most payments, 100              | about 2.5 MB |
| 60 workspaces, the [most that are stored](demo-workspaces.md#operation) | 35 to 150 MB |
| Directory of PostgreSQL after these measurements       | 130 MB  |
| Data of Kafka after about 860 events                   | 1.4 MB  |
| Program files of the seven services                    | 535 MB  |
| Images of PostgreSQL, Kafka and Redis                  | 1.3 GB  |

PostgreSQL uses the space of removed workspaces again, but does not give it back to the operating system. Kafka deletes
events after seven days.

## Which server

| Memory | Assessment                                                                                                  |
| ------ | ----------------------------------------------------------------------------------------------------------- |
| 4 GB   | **Too small to share.** 2.8 GB were in use with 10 visitors, and the operating system, a proxy and Docker come on top. It might work alone with a lower `DEMO_MAX_ACTIVE`, but that has not been tried. A demo needs all seven services |
| 8 GB   | **The smallest reasonable size.** About 4 GB remain for the system and other projects                       |
| 12 GB  | Comfortable, also with several other projects                                                               |

This follows from the measured memory. It has not been tried on any server. On a small one, launches and several visitors
at once will be slower. [Resource sizing](../observability/resource-sizing.md#which-server) has the budget in detail, also
with monitoring and four other applications.

**ARM servers are possible.** Everything above ran natively on ARM: Java, and the images of PostgreSQL, Kafka and Redis,
which exist for both `arm64` and `amd64`. Linux on ARM was only tested inside these containers.

The Java processes ran with these options, which prefer little memory to speed:

```bash
java -Xmx180m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -jar services/payment-service/target/payment-service-0.1.0-SNAPSHOT.jar
```

## What keeps it small

- **Database connections:** each service keeps one idle connection and opens more under load, up to 10, or 5 for
  reconciliation. At the end of the measurements, all six together had 41. PostgreSQL starts a process for each one.
- **Visitors share everything.** A visitor costs some hundred rows and no process of their own. The number of
  workspaces, connections and simultaneous preparations is [limited](../adr/032-demo-limits.md).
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
- Behind a proxy on the same server, all clients seem to have the same address. `GATEWAY_TRUSTED_PROXIES` has to
  [name the proxy](distributed-rate-limiting.md#who-is-a-client).
- Set a memory limit for every container and a small swap file, so that one project cannot stop the others.
