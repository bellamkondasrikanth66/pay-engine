# Benchmark results

Measured on January 1, 2027 with the [method and the limits described here](methodology.md). **All figures come from one
laptop that was short of memory.** They show how PayEngine behaves under the intended light use. They are not the
highest possible load, and they do not predict any server.

## In short

- **No unexpected answer, no timeout and no connection error** in any test under normal conditions.
- **Reads:** with 10 visitors at once, half took at most 100 ms and 95 percent at most 218 ms. The goal was 500 ms.
- **Payments:** with 10 visitors who pay in the same moment, half were finished after 351 ms and 95 percent after 710 ms.
  The goal was 2 seconds. The slowest took 2.4 seconds.
- **The books were right after every test.** See [Financial integrity](#financial-integrity).

## Environment

| What             | Value                                                                                          |
| ---------------- | ---------------------------------------------------------------------------------------------- |
| Computer         | MacBook Air, Apple M1 (4 fast and 4 efficient cores), 8 GB, macOS 15.7                          |
| Memory pressure  | 8 to 11 GB of swap were in use, mostly by other programs                                        |
| Power            | On battery, not in low power mode. Only the endurance test and the traces of slow payments ran on the charger |
| Docker           | 29.10, a virtual machine with 8 cores and 3.8 GB                                                |
| Java             | 25.0.1, for classes compiled for Java 21: `-Xmx180m -XX:+UseSerialGC -XX:TieredStopAtLevel=1`   |
| Application      | Version 0.1.0-SNAPSHOT, commit `60252e3`. The seven services ran directly on macOS             |
| PostgreSQL 18.7  | One server with six databases, at most 512 MB, settings of the image                            |
| Kafka 4.4.0      | One broker, heap 256 MB, at most 768 MB                                                         |
| Redis 8.2.13     | At most 32 MB of data, 64 MB in total                                                           |
| Load generator   | k6 2.0.0 on the same computer                                                                   |
| Security         | Everything on: sessions, CSRF tokens, quotas, workspaces, fraud rules                           |

**Data.** Every test starts with empty databases. Each visitor gets a workspace with seven accounts and some sample
payments. At the end of the longest series there were 1,001 payments, 801 transfers and 42 refunds.

**Workload, warm-up and sample counts** are explained in the [methodology](methodology.md#running-the-tests). A dash means
that there were too few samples for an honest percentile.

## Without monitoring

The services were warmed up with 30 seconds of reads and payments.

### Reads

Each visitor loads four pages in 3.2 seconds, 9 requests in total. Up to four of them are sent at once.

| Visitors | Requests | Per second | P50 | P90 | P95 | P99 | Highest | Unexpected |
| -------: | -------: | ---------: | --: | --: | --: | --: | ------: | ---------: |
| 1        | 178      | 2.8        | 48 ms  | 105 ms | 130 ms | -      | 169 ms | 0 |
| 3        | 536      | 7.8        | 51 ms  | 119 ms | 137 ms | 162 ms | 190 ms | 0 |
| 5        | 893      | 12.2       | 51 ms  | 101 ms | 114 ms | 129 ms | 137 ms | 0 |
| 10       | 1,789    | 20.5       | 100 ms | 182 ms | 218 ms | 314 ms | 560 ms | 0 |

### Payments

10 visitors for 180 seconds, all in the same rhythm, so 10 payments arrive in the same moment every 3 seconds. This is
the hardest case that the quotas allow.

| What                                              | Number | P50    | P90    | P95    | P99      | Highest  |
| ------------------------------------------------- | -----: | -----: | -----: | -----: | -------: | -------: |
| New payments, until the answer                    | 540    | 351 ms | 621 ms | 710 ms | 2,367 ms | 2,406 ms |
| Completed payments, until the final result        | 537    | 353 ms | 622 ms | 711 ms | 2,367 ms | 2,406 ms |
| Repetitions of a payment with the same key        | 120    | 23 ms  | 39 ms  | 67 ms  | -        | 74 ms    |
| Payments above the balance, refused               | 60     | 293 ms | 664 ms | -      | -        | 666 ms   |

- 537 completed and 3 were held, because their accounts had reached the sixth payment within a minute. That is
  2.6 completed payments per second, which is the pace of the test and not a limit.
- Nothing was rate limited, and no payment needed recovery. The answer was therefore always the final result.
- **The slowest payments** of more than 2 seconds came in one group of 10 at the same moment. The same happened in some
  later runs and not in others. See [the slowest payments](#the-slowest-payments).

### Everything else

| Test                                                     | Result                                                                       |
| -------------------------------------------------------- | ---------------------------------------------------------------------------- |
| The same payment 8 times at once, 3 visitors             | One payment each. P50 of all 39 requests 627 ms, highest 1,004 ms             |
| 4 payments at once, balance enough for 2                 | Exactly 2 completed for each visitor, and no negative balance                 |
| 10 complete visits, 5 at once                            | 368 requests, P50 20 ms, P95 112 ms. Every attempt to read another visitor's records was refused |
| Workspace ready, one after the other                     | 2.1 to 3.6 seconds, and 6 to 7 seconds for the first one after a start        |
| Workspace ready, 10 at the same moment                   | 11 to 14 seconds                                                             |
| Simulations, 179 in two runs                             | All passed. P50 1.1 seconds, highest 8.8 seconds. Three scenarios wait on purpose |

### Processor, memory, databases, Kafka and Redis

| What                                    | Idle     | Reads, 10 visitors | Payments, 10 visitors |
| --------------------------------------- | -------: | -----------------: | --------------------: |
| Java, processor cores                   | 0.07     | 0.35               | 0.32                  |
| PostgreSQL, processor cores             | 0.04     | 0.19               | 0.47                  |
| Java, memory of all seven processes     | 1.8 GB   | 2.0 GB             | 2.0 GB                |
| PostgreSQL, Kafka and Redis, memory     | 0.5 GB   | 0.65 GB            | 0.7 GB                |
| Database sessions                       | 12       | 53                 | 54                    |
| Requests that waited for a connection   | 0        | at most 4 in a sample | 0                  |
| Sessions that waited for a lock         | 0        | 0                  | 0                     |
| Kafka, lag in events                    | 0        | 0                  | 0                     |
| Kafka, P95 from the event to its handling | -      | at most 1 s        | at most 2.5 s         |
| Redis, P95 of a quota check             | -        | at most 50 ms      | at most 25 ms         |

- The heap of a service was never above 90 of its 180 MB.
- Garbage collection took 1 second of all seven services together in the 207 seconds of the payment test.
- Samples were taken every 5 seconds or more, so a short peak between two of them is not visible.
- There was no deadlock and no timeout while waiting for a database connection.

## Twelve minutes of everything

Four visitors came and went for 12 minutes. Every 5 seconds, each of them loaded up to eight lists and figures and made a
payment, and now and then started a simulation. All monitoring was on, and 10 percent of the requests were traced.

| What                     | Number | P50    | P90    | P95    | P99    | Highest  |
| ------------------------ | -----: | -----: | -----: | -----: | -----: | -------: |
| All requests             | 4,760  | 30 ms  | 122 ms | 172 ms | 372 ms | 3,441 ms |
| Payments                 | 621    | 130 ms | 273 ms | 341 ms | 621 ms | 3,441 ms |
| List of payments         | 621    | 40 ms  | 89 ms  | 113 ms | 254 ms | 1,468 ms |
| Simulations              | 76     | 0.9 s  | 6.3 s  | -      | -      | 8.6 s    |
| Workspace ready          | 20     | 3.6 s  | -      | -      | -      | 14.1 s   |

- All 621 payments completed, and all 76 simulations passed. There was no unexpected answer.
- **Memory levelled off:** the Java processes began with 1.86 GB, had 2.13 GB on average and ended with 2.14 GB, which was
  also the highest value. The heap rose and fell between about 40 and 88 MB without a trend.
- No event was ever behind in Kafka, and at most 11 waited in the outbox. 34 database sessions were open at the end, and
  one sample saw a request that waited for a connection.
- 75 transactions of the payment service and 73 of the ledger were rolled back. A payment above the
  balance ends with one, and so does a request that loses against an identical one. Both belong to the simulations.
- Java used 0.32 processor cores and PostgreSQL 0.19.

## What monitoring costs

Each configuration ran twice with new, empty databases, in the order A, B, C, C, B, A, so that a slow change of the
computer does not look like a result. Every cell shows both runs.

| What                                        | A: without monitoring | B: Prometheus, Alertmanager, Grafana | C: also Tempo, Loki, Alloy |
| ------------------------------------------- | --------------------: | -----------------------------------: | -------------------------: |
| Services ready after                        | 19 and 17 s           | 22 and 18 s                          | 22 and 21 s                |
| Everything ready after                      | 39 and 37 s           | 53 and 50 s                          | 60 and 53 s                |
| Java, memory while idle                     | 1,824 and 1,793 MB    | 1,829 and 1,824 MB                   | 1,876 and 1,878 MB         |
| Java, memory during payments                | 1,964 and 2,051 MB    | 2,045 and 2,031 MB                   | 2,118 and 2,123 MB         |
| Containers of monitoring, at most           | 0                     | 686 and 657 MB                       | 1,324 and 783 MB           |
| Java, processor cores during payments       | 0.33 and 0.32         | 0.33 and 0.33                        | 0.41 and 0.36              |
| Containers of monitoring, processor cores   | 0                     | 0.04 to 0.11                         | 0.16 to 0.25               |
| Reads of 10 visitors, P50                   | 88 and 88 ms          | 85 and 89 ms                         | 116 and 94 ms              |
| Reads of 10 visitors, P95                   | 174 and 168 ms        | 167 and 155 ms                       | 213 and 181 ms             |
| Payments of 10 visitors, P50                | 382 and 341 ms        | 350 and 371 ms                       | 507 and 390 ms             |
| Payments of 10 visitors, P95                | 635 and 431 ms        | 570 and 489 ms                       | 950 and 465 ms             |
| Storage after about 6 minutes of use        | 0                     | 3 MB                                 | 31 MB                      |

- **B makes no measurable difference for visitors.** The services offer their metrics in any case, and Prometheus reads
  them every 15 seconds.
- **C needs about 70 MB more in the Java processes** and somewhat more processor time. Half of the runs were slower. In
  the slow one, garbage collection took 1.5 seconds in the payment service instead of 0.6, which fits a computer that
  had moved memory to the disk.
- The memory of the containers was lower in the second run of C, because Docker's virtual machine had moved a part of it
  to its own swap. The higher value is the one to plan with.
- The figures do not overlap: Java processes run on macOS, containers in Docker. The memory that the virtual machine
  needs for itself is not included.

Comparing small differences would need many more runs on a quiet computer.

## What was examined

Earlier measurements had shown three things that nobody could explain. Each was repeated with the new measurements.

### Answers with 503 while Redis was slow

Earlier, 3 of 250 requests got `503` when 10 visitors used PayEngine at once. **Not reproduced:** the same burst was
repeated with 5 visitors and three times with 10. All 1,749 requests were answered, although more swap was in use than
before. 99 percent of the quota checks took at most 100 ms in the first burst, and at most 50 ms in the others.

To see what would happen, Redis was frozen for 0.9 seconds under load. 20 requests got `503` after the limit of 500 ms,
`payengine_redis_operations` counted exactly 20 timeouts, and everything worked again at once. This is what the earlier
answers looked like, so a short stall of Docker or macOS is a plausible cause, but it is not proven.

**Nothing was changed.** The gateway cannot check a session without Redis, so refusing is right. A longer limit would only
make visitors wait longer.

### Slower payments during simulations

Earlier, payments of another visitor took 552 instead of 228 ms while five visitors ran simulations. **Not reproduced:**

| Two other visitors, 128 reads and 64 payments each time | No simulation    | 5 visitors, 89 and 90 simulations |
| ------------------------------------------------------- | ---------------: | --------------------------------: |
| List of payments, P50                                   | 50 and 41 ms     | 35 and 36 ms                      |
| List of payments, P95                                   | 95 and 84 ms     | 67 and 75 ms                      |
| Payment, P50                                            | 160 and 162 ms   | 142 and 147 ms                    |
| Payment, P90                                            | 295 and 197 ms   | 211 and 185 ms                    |
| Database sessions, at most                              | 39 and 45        | 45 and 47                         |
| Requests that waited for a connection                   | 0                | 0                                 |
| Java, processor cores                                   | 0.20 and 0.15    | 0.38 and 0.32                     |

With simulations it was even a little faster, probably because a busy processor does not slow down between requests.
The earlier measurement had far fewer payments, and it began soon after the start of the services. Simulations do open more
database connections, but nobody had to wait for one.

### Where the time of a payment goes

Traces of 152 payments, 10 at a time:

| Part                                   | Median |
| -------------------------------------- | -----: |
| Payment service, its own work          | 135 ms |
| Ledger: the posting                    | 110 ms |
| Fraud check                            | 96 ms  |
| Both accounts, asked one after the other | 41 ms |

| Suspicion                       | Measured                                                                         | Result      |
| ------------------------------- | -------------------------------------------------------------------------------- | ----------- |
| Writing to the disk             | 0.6 ms for each commit                                                           | No          |
| Locks or too few connections    | Nobody waited                                                                    | No          |
| Polling of the workers          | About 20 very small transactions a second, 0.07 processor cores for all services | No          |
| **Many small database requests** | Around 100 for each payment, in four services. Each costs 0.25 ms alone, and 0.7 to 1.7 ms with 10 to 30 clients | **Yes** |

Inside the container, the same request takes 0.04 to 0.14 ms. Most of it is therefore the way from macOS into Docker's
virtual machine, which does not exist on a Linux server.

### The slowest payments

In some runs, all 10 payments of one moment took 1 to 2.4 seconds. To find out why, every payment of another run of 180
seconds was traced, and every garbage collection and every slow statement was logged. Three such groups appeared. In the
slowest one, each payment took about 1.6 seconds:

| Suspicion                  | Measured                                                                                        |
| -------------------------- | ----------------------------------------------------------------------------------------------- |
| One slow step              | No. Every step was slower at the same time: accounts, fraud check, ledger and the quota in Redis |
| Garbage collection         | No. No service paused for more than 40 ms at that moment                                        |
| Locks or checkpoints       | No. PostgreSQL logged none                                                                      |
| The computer               | **Yes.** All eight cores together were 75 to 94 percent busy in that minute, and the seven services needed only 5 percent of them |
| The virtual machine        | **Yes.** PostgreSQL needed more than 100 ms for the simplest requests, and in the third group 160 to 197 ms for an *empty* one |

An empty request can only take that long if the database gets no processor time, or if its memory has to be read back from
the disk. The rest of the load were the databases, k6, tracing and other programs, and how much each of them took is not
known. Nothing in PayEngine points to a cause, so nothing was changed.

The same log showed something else: about one minute after the start, and rarely later, each service pauses for 0.1 to
0.5 seconds because Java cleans up its compiled code (`CodeCache GC Threshold`). It did not cause the slow groups, and
was left as it is.

## Before and after

One thing was worth changing. The fraud service stored the results of its six rules one by one. It now sends them
together (`hibernate.jdbc.batch_size`), in the same transaction as before. Two runs with and two without it, in turns, each
with 180 payments of 10 visitors:

| Median                     | Before            | After            |
| -------------------------- | ----------------: | ---------------: |
| Fraud check                | 96 and 86 ms      | 72 and 75 ms     |
| Whole payment, for the visitor | 420 and 409 ms | 406 and 479 ms  |

The fraud check became about a fifth faster. **The whole payment did not change measurably,** because its time varies by
more than that. The ledger and the payment service still write one by one: they recognize repetitions by the name of a
violated constraint, and such a gain is not worth any risk there.

Not changed, because nothing was measured that would justify it: time limits, sizes of connection pools, heap sizes and
the intervals of the workers.

## Failures

Three visitors kept reading and paying while one part after the other was stopped and, as soon as its alert had fired,
started again.

| Stopped              | Alert after | Alert ended after | Meanwhile, for the visitors                       | After the start                                      |
| -------------------- | ----------: | ----------------: | ------------------------------------------------- | ---------------------------------------------------- |
| Redis                | 90 s        | 25 s              | 78 requests were refused with `503`               | Sessions are gone, so visitors [launch again](../adr/029-anonymous-visitor-sessions.md) |
| Kafka                | 212 s       | 41 s              | Nothing. All 126 payments completed               | 249 events had waited in the database and were published |
| `ledger-service`     | 79 s        | 10 s              | 36 payments were postponed. Balances answered `503` | All payments were finished after 69 s              |
| `fraud-service`      | 85 s        | 25 s              | 39 payments were postponed and never sent unscreened | All payments were finished after 53 s             |
| `notification-service` | 89 s      | 25 s              | Nothing. All 66 payments completed                | Notifications were caught up                         |

- Each time, the alert that names the cause fired. Consequences such as `PublishingFails` and `ServiceSuspended` fired as well.
- The times to the alert contain the waiting time of each rule, 1 minute for a service, and for Kafka 2 minutes after
  the oldest event has waited for 1 minute.
- The ledger was checked after all five outages: no payment was lost and none was posted twice.

## Financial integrity

After every series, [`finances.py`](financial-verification.md) compared the databases directly. It waited until no work was
open, and until the reconciliation had examined every payment.

| After                          | Payments | Transfers | Refunds | Debits = credits    | Deviations | Reconciliation    |
| ------------------------------ | -------: | --------: | ------: | ------------------: | ---------: | ----------------- |
| Reads, payments, repetitions   | 1,001    | 801       | 42      | 1,147,233.58 USD    | 0          | No open finding   |
| Simulations and visits         | 649      | 446       | 55      | 1,017,725.78 USD    | 0          | No open finding   |
| Five outages                   | 510      | 462       | 16      | 434,778.46 USD      | 0          | No open finding   |
| Endurance test                 | 901      | 796       | 35      | 583,870.00 USD      | 0          | No open finding   |
| A hibernation of 7 hours during a test | 336 | 285 | 17    | 338,664.00 USD      | 0          | No open finding   |

The last row was not planned: the battery was empty during the first attempt of the endurance test, and the
computer stopped in the middle of it. That attempt does not count as a measurement, but the books were right afterwards.

*Deviations* are the sum of twelve checks, such as negative balances, postings without a payment, payments with two
postings, and entries in a foreign workspace.

## Known limits

- **One computer, and a busy one.** k6, the services and the containers shared 8 GB and eight cores with other programs.
  The P95 of two equal runs could differ by a factor of two.
- **The quotas are the limit of the load.** What PayEngine could do without them was not measured.
- **The slowest payments come from a busy computer.** What exactly kept it busy is not known. See
  [what was examined](#the-slowest-payments).
- **Percentiles of small groups are missing on purpose.** The table of simulations has no P99, for example.
- **Nothing was measured on Linux, on a server or through the internet.**
- **Twelve minutes are not weeks.** Slow growth of memory or of the databases would not have been noticed.

## Recommended configuration

For a small server with at most 10 visitors at a time:

- 180 MB of heap for each service, `-XX:+UseSerialGC` and `-XX:TieredStopAtLevel=1`, as measured here
- The limits of the containers in `docker-compose.yml`, and the connection pools as they are
- Prometheus and Alertmanager all the time. Tempo and Loki only to examine something, with 10 percent of all requests

[Resource sizing](../observability/resource-sizing.md) explains how much memory that needs and what it says about a server.
