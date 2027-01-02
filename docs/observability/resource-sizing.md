# Resource sizing

How much memory, processor and disk PayEngine needs with and without monitoring, and what that says about a server. The
figures were [measured on a laptop](../performance/benchmark-results.md) before the public deployment. **No measurement of the
public server is recorded,** so every statement about a server below is an estimate.

These are Java processes outside of containers. [Resources of the containers](../deployment/resources.md) has the
figures for the whole application in Docker.

## Four numbers that are easily mixed up

| Number                 | Example                 | Meaning                                                             |
| ---------------------- | ----------------------- | ------------------------------------------------------------------- |
| Limit of the heap      | 180 MB                  | The most that Java may use for objects. Chosen with `-Xmx`          |
| Used heap              | at most 87 MB           | What is in it, including objects that are no longer needed          |
| Memory of the process  | 212 to 342 MB           | Heap, classes, compiled code and threads. **This counts**           |
| Memory of a container  | PostgreSQL 327 MB       | Its processes and the files that it keeps in memory                 |

The memory of the whole computer contains all of them, and everything else that runs there.

## Measured

Highest values with 10 visitors who pay at the same time, without and with full monitoring:

| Process                  | Idle   | Busy   | Busy, with traces and log files | Limit of the container |
| ------------------------ | -----: | -----: | -----: | -----: |
| `api-gateway`            | 203 MB | 217 MB | 236 MB |        |
| `account-service`        | 268 MB | 281 MB | 304 MB |        |
| `payment-service`        | 269 MB | 320 MB | 342 MB |        |
| `ledger-service`         | 265 MB | 303 MB | 322 MB |        |
| `fraud-service`          | 265 MB | 287 MB | 304 MB |        |
| `notification-service`   | 264 MB | 281 MB | 296 MB |        |
| `reconciliation-service` | 294 MB | 309 MB | 324 MB |        |
| **All services**         | **1.8 GB** | **2.0 GB** | **2.1 GB** |        |
| PostgreSQL               | 105 MB | 327 MB |        | 512 MB |
| Kafka                    | 397 MB | 652 MB |        | 768 MB |
| Redis                    | 19 MB  | 19 MB  |        | 64 MB  |
| **PayEngine**            | **2.3 GB** | **3.0 GB** | **3.1 GB** | |
| Prometheus               | 229 MB | 236 MB |        | 288 MB |
| Grafana                  | 319 MB | 375 MB |        | 384 MB |
| Alertmanager and receiver | 74 MB | 82 MB  |        | 112 MB |
| **Basic monitoring**     | **0.6 GB** | **0.7 GB** | | 0.8 GB |
| Tempo                    | 155 MB | 227 MB |        | 288 MB |
| Loki                     | 202 MB | 236 MB |        | 256 MB |
| Alloy                    | 112 MB | 176 MB |        | 176 MB |
| **Full monitoring**      | **1.1 GB** | **1.3 GB** | | 1.5 GB |

**Processor:** idle, everything together used about a third of one core of an Apple M1. Payments of 10 visitors used 0.3
to 0.5 cores for Java and up to 1.0 for the databases. The busiest moment was 5 visitors who launched a demo at the
same time, with 1.4 cores for Java alone.

**Starting** all services took 17 to 25 seconds here, with up to three at the same time.

## Disk

| What                                                   | Size                                                     |
| ------------------------------------------------------ | -------------------------------------------------------- |
| Images of PostgreSQL, Kafka and Redis                  | 1.3 GB                                                   |
| Images of basic monitoring, and of full monitoring     | 2.5 GB, and 3.6 GB                                       |
| Program files of the services                          | 0.5 GB                                                   |
| Data of PostgreSQL, with the records of an hour of tests | 0.2 GB                                                 |
| Data of Kafka                                          | 0.3 GB. Events are deleted after 7 days                  |
| Prometheus                                             | At most 0.5 GB, or 48 hours                              |
| Log files                                              | At most about 0.3 GB                                     |
| Tempo and Loki                                         | 48 hours of data. 12 minutes with 4 busy visitors added 11 MB and 7 MB, so two days of the same would be about 2.7 GB and 1.6 GB |

## Which server

The budget for one server, with the highest measured values:

| What                                              | Memory      |
| ------------------------------------------------- | ----------: |
| PayEngine                                         | 3.1 GB      |
| Prometheus and Alertmanager, without Grafana      | 0.3 GB      |
| Linux, Docker and a reverse proxy (an assumption) | 0.7 GB      |
| **Together**                                      | **4.1 GB**  |
| Grafana, while somebody looks at it               | 0.4 GB      |
| Tempo, Loki and Alloy, while something is examined | 0.6 GB     |

| Server               | Assessment                                                                                       |
| -------------------- | ------------------------------------------------------------------------------------------------ |
| 4 GB, 2 processors   | **Not enough.** PayEngine, the system and Prometheus already need all of it. One peak, and Linux stops a process |
| **8 GB, 2 processors** | **Recommended.** About 3.9 GB remain. That is enough for four other small applications with up to 0.7 GB each and 1 GB of reserve |
| 16 GB, 4 processors  | Comfortable. Needed if the other applications are as large as PayEngine, or if everything is monitored all the time |

For 8 GB and 2 processors:

| Setting                          | Recommendation                                                                       |
| -------------------------------- | ------------------------------------------------------------------------------------ |
| Heap of each service             | 180 MB, with `-XX:+UseSerialGC -XX:TieredStopAtLevel=1`. No service ever filled half of it |
| Limit for each service           | 448 MB, which [the containers](../deployment/resources.md#limits) use                |
| Connections to PostgreSQL        | At most 10 for each service and 5 for reconciliation, so 55 together. Up to 54 were open, and none had to wait during payments |
| Kafka                            | 256 MB of heap, 768 MB in total                                                      |
| PostgreSQL, Redis                | 512 MB, and 64 MB of which 32 MB are data                                            |
| Visitors at the same time        | Start with 5 (`DEMO_MAX_ACTIVE`), and measure before allowing 10                     |
| Simulations at the same time     | Start with 2 (`SIMULATION_MAX_RUNNING`)                                               |
| Monitoring all the time          | Prometheus and Alertmanager. They are what notices a problem at night                |
| Grafana                          | Only when needed, through an SSH tunnel. Prometheus collects without it, so `docker stop payengine-observability-grafana-1` loses nothing |
| Tempo, Loki and Alloy            | Off. Start them to examine something, with the default of 10 percent of all requests |
| Retention                        | 48 hours or 512 MB for metrics, 48 hours for traces and logs                         |
| Disk                             | At least 30 GB, because the images of several applications need the most             |
| Swap file                        | 2 GB as a safety net. If it is used all the time, the server is too small            |

Two processors are enough on average, but the start of all services and several launches at the same moment will take
longer than here. AWS offers inexpensive types that may only use a part of their processors continuously. The idle
third of a core counts towards that part, so check the credits of such a type before choosing it.

## How a server differs from this laptop

| Difference                   | Consequence                                                                                |
| ---------------------------- | ------------------------------------------------------------------------------------------ |
| Processor                    | An M1 core is fast, and there are eight. Two processors of a server are often two threads of one core |
| ARM or Intel                 | All images exist for `arm64` and `amd64`, and Java runs on both. Only ARM was measured      |
| No virtual machine for Docker | Every [database request](../performance/benchmark-results.md#where-the-time-of-a-payment-goes) should be faster, and the memory of the virtual machine is not needed |
| Disk                         | A network disk confirms a write later than the SSD of a laptop. A payment waits for several of them |
| Memory                       | macOS compresses memory, Linux does not. The figures above include what was compressed      |
| Network                      | The time to the visitor is added. Here it was zero                                          |

The [tests](../performance/methodology.md) have not been repeated on a server. Never run them against the public demo.
