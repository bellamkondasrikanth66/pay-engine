# Troubleshooting

One section for each [alert](alerting.md). In general: look at the dashboard *System Overview* first, then search the
[logs](centralized-logging.md#searching) for the service and the time.

**Never correct money by hand.** The databases refuse changes to the ledger's history, and recovery is always possible
from the stored state.

## ServiceDown

1. Does the process run? `curl http://localhost:<port>/actuator/health/readiness` shows whether it works.
2. It runs, but Prometheus does not reach it: compare `METRICS_TOKEN` of the service with the one of Prometheus.
   `http://localhost:9090/targets` shows the reason. `401` means another token. A service without the setting refuses
   every collector.
3. It does not run: the last lines of its log say why. Most often the database cannot be reached, or a setting is missing.
4. Start it again. Unfinished payments continue by themselves.

Payments stay safe meanwhile. Without the fraud service, a payment is held or repeated, and without the ledger service
it waits.

## ServerErrors

Also for `VisitorsSeeErrors`.

1. *System Overview* shows which kind of request fails, and since when.
2. Search the logs for `{service="...", level="ERROR"}` and open the trace of one failed request. The deepest span with
   an error is the cause.
3. All requests fail with `503`: see [RedisUnavailable](#redisunavailable) and [ServiceSuspended](#servicesuspended).

## SlowRequests

1. *P95 latency by kind of request* shows what is slow.
2. Open a slow trace, for example with `{ name = "payment.create" && duration > 2s }`. The longest span without children
   is where the time went.
3. Compare with *JVM and Database*: waiting for a connection, statements that wait for a lock, long pauses of the
   garbage collection, or a processor in full use.
4. On this computer, a full memory is the usual reason. `sysctl vm.swapusage` on a Mac, `free -m` on Linux.

## ServiceSuspended

The gateway stops sending requests to a service after half of them have failed, and tries again after 10 seconds. The
service itself has the problem: see [ServiceDown](#servicedown) or [SlowRequests](#slowrequests) for it.

## DatabasePoolExhausted

Also for `DatabaseConnectionsRefused`.

1. *Statements that wait for a lock* above zero: a long transaction holds a lock. This query shows it:

   ```sql
   SELECT pid, pg_blocking_pids(pid), state, now() - xact_start AS age, left(query, 80)
   FROM pg_stat_activity WHERE wait_event_type = 'Lock' OR cardinality(pg_blocking_pids(pid)) > 0;
   ```

2. No locks, but slow statements: PostgreSQL lacks processor or memory. `docker stats` shows it.
3. **Do not simply enlarge the pool.** More connections compete for the same processor and the same locks. First find
   out what the existing ones wait for.

## RedisUnavailable

Without Redis, the gateway can check neither sessions nor quotas. It refuses requests with `503`, because letting them
through would be unsafe.

1. `docker compose ps redis` and `docker compose logs redis`.
2. Redis runs, but refuses to write: compare `payengine_redis_memory_used_bytes` with its limit.
3. Start it again. The gateway connects by itself. Sessions are stored on disk, so visitors can continue.

## MemoryPressure

1. *Heap after a collection* shows whether memory is really needed or only not collected yet.
2. It grows steadily for hours: a leak. Write a heap dump **on the computer itself** with `jcmd <pid> GC.heap_dump`.
   There is no address for that on purpose, because a dump contains everything that the service knows.
3. It rises with the number of visitors: enlarge `-Xmx` if the computer has the memory. See
   [Resource sizing](resource-sizing.md).

## MeasurementsMissing

The service runs, but cannot ask its database or Redis for the values of its metrics. Look for other alerts first. Until
it can, the values are missing in the dashboards.

## EventsNotPublished

Also for `PublishingFails`. Events wait in the outbox of the service, together with the change that they describe. They
are not lost.

1. `docker compose ps kafka`. After an interruption of Kafka, everything is published by itself within a minute or two.
2. *Given up* above zero: Kafka refused an event permanently. See
   [Transactional outbox](../architecture/transactional-outbox.md) for how to publish it again. Later events of the same
   payment wait for it, so that the order stays right.

Payments work meanwhile. Notifications and the verification by the reconciliation service are late.

## ConsumerLag

1. Does the service run, and does *Time to handle an event* grow? Then see [SlowRequests](#slowrequests).
2. *Failed deliveries* above zero: one event fails again and again, and the others wait behind it. It is moved to the
   dead-letter topic after a few attempts.

## DeadLetters

An event could not be handled. `reason` says why:

| Reason                       | Meaning                                                        |
| ---------------------------- | -------------------------------------------------------------- |
| `MALFORMED_JSON`, `INVALID_EVENT` | The contents are wrong. The publisher has an error        |
| `UNSUPPORTED_SCHEMA_VERSION` | The publisher is newer than the consumer                       |
| `UNKNOWN_WORKSPACE`          | The event names no workspace that exists                       |
| `PROCESSING_FAILED`          | The consumer failed repeatedly. Its log has the error           |

Correct the cause, then run `./scripts/replay-dead-letter.sh`. Handling an event twice has no effect.

## LedgerIntegrityViolated

The journal of a workspace and its balances contradict each other. **This must never happen.** Database constraints
prevent it, so it means a defect, or that somebody changed the database directly.

1. Stop the ledger service. Payments then wait and lose nothing.
2. Make a backup of the database before anything else.
3. The view `balance_discrepancies` names the accounts. See [Ledger database](../database/ledger-service.md).
4. Do not correct a balance. Find out how it could differ.

## FinancialDiscrepancy

The reconciliation service asked both sides, waited, asked again, and they still differ.

1. Open the case: [Reconciliation API](../api/reconciliation-service.md). It contains the evidence of both sides.
2. Read the type in [Financial reconciliation](../architecture/financial-reconciliation.md). A payment that is completed
   without a transfer is more urgent than a description that differs.
3. Follow the payment with its correlation ID in the logs.

## SimulationProvedWrong

A scenario has compared balances, ledger entries and payments of a visitor, and something did not fit. This is treated
like a real error, because the scenario uses the real services.

1. Open the run: its evidence names the expectation that failed.
2. Check [FinancialDiscrepancy](#financialdiscrepancy) and [LedgerIntegrityViolated](#ledgerintegrityviolated).

## RecoveryStuck

Recovery normally finishes or gives up after about 10 minutes.

1. Does the payment service run, and does *Recovery attempts* show any? If not, its worker has stopped. Start the
   service again.
2. Search the logs for `payment.recover` and the reference.

## OutcomeUnresolved

The ledger never gave a clear answer, so nobody knows whether money was moved. An operator compares the payment with the
ledger and decides: [Manual review](../architecture/manual-review.md).

Held payments (`FRAUD_REVIEW`) are not meant. They have not moved any money and can wait.

## ReconciliationOverdue

1. Does the reconciliation service run? *Runs by result* shows whether runs fail or are partial.
2. `PARTIAL` means that the payment or ledger service did not answer.
3. Until a run succeeds, **the absence of findings proves nothing.**

## DemoCapacityReached

Ten visitors can use the demo at the same time, and 60 workspaces can be stored. New visitors see that the demo is full.

1. Many active workspaces: sessions end by themselves after 30 minutes without activity.
2. Many stored ones: see [DemoCleanupFails](#democleanupfails).
3. The limits protect the computer. Before raising them, read [Resource sizing](resource-sizing.md).

## DemoPreparationFails

The preparation of a workspace needs the account, ledger, payment and notification services, and has two minutes. Search
the logs of the account service for the correlation ID of `workspace.prepare`. The visitor can simply try again.

## DemoCleanupFails

An ended workspace is removed only after all its payments are finished and all events are handled.

1. Check [RecoveryStuck](#recoverystuck), [EventsNotPublished](#eventsnotpublished) and [ConsumerLag](#consumerlag).
2. The log of the account service says which service asked to wait.
