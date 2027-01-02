# Resources of the containers

What the whole application needs in Docker, and what that says about a server.

Measured on January 1, 2027 with a new deployment: Apple M1 with 8 processors, macOS, and Docker Desktop with 3.9 GB of
memory. **This is a laptop.** Docker runs in a virtual machine there, and a Linux server will give other figures. Nothing
was measured on one.

## Memory

Each step took one minute. Every visitor had a demo of their own, loaded the overview every five seconds and sent a
payment every fifteen seconds. This is light use, and **not a load test**.

| Container                | Without visitors | 1 visitor | 5 visitors | 10 visitors | Highest |
| ------------------------ | -------: | -------: | -------: | -------: | -------: |
| `web`                    | 8 MB     | 10 MB    | 11 MB    | 11 MB    | 12 MB    |
| `api-gateway`            | 188 MB   | 202 MB   | 211 MB   | 214 MB   | 215 MB   |
| `account-service`        | 267 MB   | 275 MB   | 281 MB   | 287 MB   | 290 MB   |
| `payment-service`        | 268 MB   | 310 MB   | 316 MB   | 320 MB   | 325 MB   |
| `ledger-service`         | 266 MB   | 304 MB   | 308 MB   | 312 MB   | 316 MB   |
| `fraud-service`          | 263 MB   | 285 MB   | 289 MB   | 292 MB   | 295 MB   |
| `notification-service`   | 257 MB   | 273 MB   | 279 MB   | 280 MB   | 284 MB   |
| `reconciliation-service` | 312 MB   | 314 MB   | 318 MB   | 320 MB   | 324 MB   |
| `postgres`               | 94 MB    | 112 MB   | 164 MB   | 227 MB   | 243 MB   |
| `kafka`                  | 423 MB   | 422 MB   | 424 MB   | 436 MB   | 446 MB   |
| `redis`                  | 11 MB    | 10 MB    | 10 MB    | 10 MB    | 14 MB    |
| **Everything**           | **2.4 GB** | **2.5 GB** | **2.6 GB** | **2.7 GB** | **2.7 GB** |
| Processor, average       | 0.3 cores | 0.5 cores | 0.9 cores | 1.2 cores |          |
| Processor, highest       | 1.0 cores | 2.3 cores | 4.2 cores | 5.9 cores |          |
| Connections to PostgreSQL |          | 14       | 31       | 49       | limit 80 |

- This is the memory that `docker stats` shows, without files that Linux only keeps while there is room. Nothing had been
  moved to the swap space: a repetition with that figure found 0 MB, and a sum within 3 percent of the table.
- **The heap is the smaller part.** After the last step, the Java programs had 36 to 80 MB of objects, of the 180 MB that
  they may use. Another 90 to 153 MB each were classes, compiled code and threads, which `-Xmx` does not limit.
- All garbage collections together took 0.6 to 1.7 seconds for each program since its start.
- No container was restarted, and none reached its limit.

## Limits

| Container                    | Limit  | Highest measured | Reason                                                        |
| ---------------------------- | -----: | -----: | ----------------------------------------------------------------------- |
| Each of the seven services   | 448 MB | 325 MB | 180 MB of heap, up to 153 MB of other Java memory, and room for both to grow |
| `kafka`                      | 768 MB | 446 MB | 256 MB of heap. [Under more load](../observability/resource-sizing.md#measured) it needed 652 MB |
| `postgres`                   | 512 MB | 243 MB | One process for each connection. Under more load it needed 327 MB       |
| `redis`                      | 64 MB  | 14 MB  | At most 32 MB of data                                                   |
| `web`                        | 48 MB  | 12 MB  |                                                                         |

A limit protects the computer from one broken container. It is not what the container needs, so the limits add up to more
than the computer has to provide. All of them together would be 4.5 GB.

With 384 MB, which was tried first, a service with a completely filled heap would have exceeded its limit, and Linux would
have stopped it in the middle of its work. There is no limit for the processor, because the start needs several cores for
a short time.

## Time

| Step                                                          | Time           |
| ------------------------------------------------------------- | -------------: |
| First build, with the download of all packages                | about 1 minute |
| Build without cached layers, but with the cached packages     | 57 s           |
| Build again without a change                                  | 2 s            |
| First start with empty databases, until everything is healthy | 53 s           |
| Later start                                                   | 43 to 50 s     |
| `stop`                                                        | 6 s            |
| A service that was killed, until it is healthy again          | 9 to 24 s      |

The start is the busiest moment: 2.1 cores on average, and 4.6 at the highest point. Another start reached 7.9.
The time for downloads depends on the connection. The base images were already there.

## Images

| Image                         | Size on the disk |
| ----------------------------- | --------: |
| Each of the seven services    | 428 to 476 MB |
| `web`                         | 35 MB     |
| `postgres`                    | 447 MB    |
| `kafka`                       | 730 MB    |
| `redis`                       | 113 MB    |

Docker Desktop counts the compressed and the unpacked copy. Unpacked, a service has 270 to 293 MB, and `web` 18 MB. To
download `payment-service` from a registry would mean 163 MB, and `web` 11 MB.

Five of the seven services have the same libraries and share all but less than 1 MB. Together the seven need about
0.75 GB and not 3 GB. After a change of the code, only that last small part is new.

On a computer that builds the images, the cache of Docker needs several GB more. The monitoring images have 2.4 GB, and
3.5 GB with Tempo, Loki and Alloy.

**Data:** each new database has 8 to 12 MB. The volume of PostgreSQL had 149 MB, and that of Kafka 2 MB.

## Monitoring

| Containers                                | Average | Highest of each one                                                |
| ----------------------------------------- | ------: | ------------------------------------------------------------------ |
| Basic: Prometheus, Alertmanager, its receiver, Grafana | 0.3 GB | Grafana 362 MB, Prometheus 163 MB, Alertmanager 48 MB |
| Full: also Tempo, Loki and Alloy          | 0.5 GB  | Grafana 366 MB, Loki 177 MB, Tempo 173 MB, Alloy 158 MB, Prometheus 130 MB |

With basic monitoring, everything fits into the 3.9 GB. **Full monitoring is at the edge.** It worked, with a trace through
five services and log entries of all seven, but 0.7 GB of all containers had been moved to the swap space, and that was
practically full. So the figure for full monitoring is too low. Over a longer time and with more load,
[0.7 GB and 1.3 GB](../observability/resource-sizing.md#measured) were measured outside of these containers. Use those
for planning.

## What this says about a server

**This is an estimate.** It uses the highest measured values and one assumption.

| What                                              | Memory     |
| ------------------------------------------------- | ---------: |
| PayEngine in containers                           | 2.7 GB     |
| Prometheus and Alertmanager, without Grafana      | 0.3 GB     |
| Linux and Docker (an assumption, not measured)    | 0.7 GB     |
| **Together**                                      | **3.7 GB** |

With the higher values of the [longer tests](../observability/resource-sizing.md#which-server) it is 4.1 GB.

| Server               | Assessment                                                                                |
| -------------------- | ----------------------------------------------------------------------------------------- |
| 4 GB                 | Not enough. There would be no reserve for a single peak                                   |
| 8 GB, 2 processors   | Enough memory for PayEngine, about 4 GB remain. With 1 GB of reserve, 3 GB are left for other applications |
| 16 GB, 4 processors  | For several applications that are as large as PayEngine, or monitoring all the time       |

**The processor will be the bottleneck of a small server, not the memory.** Ten visitors used 1.2 fast cores on average and
5.9 for a moment. With two processors, such moments and the start will take several times as long. Begin there with
`DEMO_MAX_ACTIVE=5` and `SIMULATION_MAX_RUNNING=2` and measure before allowing more. Inexpensive types at AWS may use only
a part of their processors all the time, and PayEngine without visitors already uses 0.3 cores.

**Whether five applications fit on one server is not proven.** It depends on the other four, which nobody has measured.
If each one needs no more than 0.7 GB and hardly any processor time, the memory of 8 GB would be enough. Four more of this
size would need about 11 GB in addition and do not fit.

The images should be [built elsewhere](overview.md#before-a-server-on-the-internet): Maven needs memory and processors
that the running application would miss.

## Measuring again

```bash
./scripts/test-deployment.sh scenarios
DEPLOY_HOME="$PWD/.deploy-test" python3 infrastructure/deploy/tests/measure.py result.json 60
```

The first command creates the separate test deployment. The second one restarts it and measures. It refuses any other
deployment.
