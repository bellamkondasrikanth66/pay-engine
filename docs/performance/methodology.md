# Performance tests

The tests answer three questions: how quickly PayEngine answers a few visitors, what it needs for that, and whether all
money is still right afterwards. They use [k6](https://k6.io), and are in [`performance`](../../performance).

The results are in [Benchmark results](benchmark-results.md).

## An environment of its own

`performance/environment.sh` starts a second, complete PayEngine with its own Compose project, ports, passwords and
volumes. **The tests cannot reach any other environment,** because the address is written into them:

| Part                                  | Development     | Performance tests |
| ------------------------------------- | --------------- | ----------------- |
| Gateway                               | 8080            | 18080             |
| Services                              | 8081 to 8086    | 18081 to 18086    |
| PostgreSQL, Kafka, Redis              | 5432, 9092, 6379 | 15432, 19092, 16379 |
| Grafana, Prometheus, Alertmanager     | 3000, 9090, 9093 | 13000, 19090, 19093 |
| Compose project                       | `payengine`     | `payengine-performance` |

Stopping it removes everything, including all records.

## Security stays on

Every virtual user is a visitor: it starts a demo, gets a cookie, repeats the CSRF token and stays within all quotas.
Nothing is called directly except the gateway. Only two settings differ from a normal installation:
`DEMO_LAUNCHES_PER_HOUR` and `DEMO_RESETS_PER_HOUR` are 2,000, because all virtual users have the same address.

This has a consequence for the numbers. **They do not show the highest throughput that PayEngine could reach.** At most
10 visitors can be active, and each one may send 120 reads and 30 payments a minute. The fraud rules hold the sixth
payment of an account within a minute. The tests measure the intended use up to these limits.

## Running the tests

```bash
./mvnw clean package -DskipTests
./performance/environment.sh up          # or: up monitoring, up full
./performance/run.sh smoke
./performance/run.sh reads VISITORS=5 DURATION=60s
./performance/environment.sh down
```

`run.sh` runs one test, measures processes and containers meanwhile, and then [checks the
ledger](financial-verification.md). With `FINANCES=no` it leaves out the last step, which waits for two minutes until the
reconciliation has examined every payment.

| Test          | What it does                                                          | Settings              |
| ------------- | --------------------------------------------------------------------- | --------------------- |
| `smoke`       | One visitor uses the most important functions once                    |                       |
| `reads`       | 9 requests of the pages in 3.2 seconds for each visitor               | `VISITORS`, `DURATION` |
| `payments`    | 20 payments a minute for each visitor: most complete, every 10th exceeds the balance, every 5th is sent twice | `VISITORS`, `DURATION` |
| `visitors`    | Complete visits with reading, a payment, a simulation and attempts to read records of another visitor | `VISITORS`, `VISITS` |
| `simulations` | Simulations at the same time, while two other visitors read and pay. `GROUP=3` starts three in a row, `SCENARIOS` is a list separated by commas | `ACTIVE`, `DURATION`, `GROUP`, `SCENARIOS` |
| `idempotency` | The same payment 8 times at once, and 4 payments of which the balance is enough for 2 | `VISITORS` |
| `burst`       | All visitors start in the same moment and send 25 requests each without a pause, 5 of them payments | `VISITORS`, `ROUNDS` |
| `soak`        | Everything together for 12 minutes, with visitors who come and go     | `VISITORS`, `DURATION` |

None of them is part of `./mvnw verify`.

### Failures

```bash
./performance/environment.sh up monitoring
./performance/failures.sh                # all five, or for example: failures.sh redis
```

Under a light load, this stops Redis, Kafka, the ledger, fraud and notification services one after the other. Each time it
waits until the right alert fires, starts the part again, and waits until the alert has ended and every payment is
finished.

## Warm-up

Java compiles code while it runs, so the first requests are slow. Before the measured tests, `reads` and `payments` run
for 30 seconds each, and their results are not used. The services run with the options for
[a small server](../architecture/small-server.md): `-Xmx180m -XX:+UseSerialGC -XX:TieredStopAtLevel=1`.

## What is measured

| Measurement                        | Source                                                                             |
| ---------------------------------- | ---------------------------------------------------------------------------------- |
| Latency, throughput, results       | k6, from the view of a client on the same computer                                 |
| Memory of the Java processes       | `top` on a Mac. Unlike `ps`, it includes memory that macOS has compressed           |
| Processor time of the processes    | `ps`, the difference between the beginning and the end                             |
| Containers                         | `docker stats`                                                                     |
| Heap, garbage collection, connections, lag, Redis | The metrics of the services, read directly. Prometheus is not needed |

- **Heap, process and computer are different things.** The process includes the heap, and the containers are counted
  separately, so *Java* plus *containers* is what PayEngine needs. The containers' share of Docker's virtual machine
  is included, but not the machine itself.
- **Times at the server are upper limits.** They come from buckets: "P95 at most 10 ms" means between 5 and 10 ms.

## How results are counted

| Group          | Meaning                                                       | A problem |
| -------------- | ------------------------------------------------------------- | --------- |
| successful     | Status 2xx                                                    | no        |
| refused        | An expected decision, such as not enough money                 | no        |
| rate limited   | Above a quota                                                 | no, but it is reported |
| server error   | Status 5xx                                                    | **yes**   |
| timeout, connection | No answer                                                | **yes**   |

- Every request counts, and none is left out of the percentiles.
- **Some payments are held, and that is right.** The sample payments from the opening of a workspace count towards the
  fraud rule for the frequency as well. An account that pays at once can therefore reach its sixth payment within a
  minute. Each result names how many were held.
- **Percentiles need enough samples.** P90 is given from 50 samples, P95 from 100 and P99 from 500, so that at least
  five samples are above it. Otherwise a dash is shown.
- Different durations are kept apart: the answer to a payment, its final result, the preparation of a workspace, and
  simulations, some of which wait on purpose.

## Limits of the method

- k6, the services, the databases and everything else share one computer, and take processor time and memory from each
  other. On a server, network and hardware would be different in both directions.
- The computer had little free memory and used swap during the tests. Each result names how much.
- The load is open to chance: differences of a few percent between two runs mean nothing.
- Twelve minutes say nothing about weeks.
