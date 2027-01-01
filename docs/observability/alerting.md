# Alerting

Prometheus evaluates the [rules](../../infrastructure/observability/prometheus/rules/alerts.yml) every 15 seconds, and
Alertmanager groups what they report. A small local receiver prints every notification. **Nothing is sent to email, chat
or any other service.**

```bash
./scripts/observability.sh alerts   # notifications of the last two days
```

A deployment would add its own receiver in `alertmanager.yml`.

## Two levels

- **Critical:** visitors or money are affected now.
- **Warning:** somebody should look at it today.

| Alert                        | Level    | Condition                                                                | For    |
| ---------------------------- | -------- | ------------------------------------------------------------------------ | ------ |
| `ServiceDown`                | critical | A service does not answer Prometheus                                      | 1 min  |
| `VisitorsSeeErrors`          | critical | More than 10 % of the gateway's requests fail, and at least 10 in 5 min   | 2 min  |
| `ServerErrors`               | warning  | More than 5 % of a service's requests fail, and at least 5 in 5 min       | 3 min  |
| `SlowRequests`               | warning  | P95 above 2 s                                                             | 10 min |
| `ServiceSuspended`           | warning  | The gateway stopped sending requests to a service                         |        |
| `DatabaseConnectionsRefused` | critical | No connection within the time limit                                       |        |
| `DatabasePoolExhausted`      | warning  | Threads wait for a connection                                             | 1 min  |
| `RedisUnavailable`           | critical | Redis does not answer the gateway                                         | 1 min  |
| `MemoryPressure`             | warning  | The heap is 90 % full after a collection, or collections take 20 % of the time | 5 min |
| `MeasurementsMissing`        | warning  | A service cannot ask for the values of its metrics                        | 5 min  |
| `EventsNotPublished`         | warning  | The oldest event has waited for more than 1 min                           | 2 min  |
| `EventsNotPublished`         | critical | It has waited for more than 15 min, or events were given up               | 1 min  |
| `PublishingFails`            | warning  | Kafka refused more than 3 attempts in 5 min                               | 2 min  |
| `ConsumerLag`                | warning  | A service is more than 100 events behind                                  | 5 min  |
| `DeadLetters`                | warning  | An event was put aside                                                    |        |
| `LedgerIntegrityViolated`    | critical | Journal and balances contradict each other                                |        |
| `FinancialDiscrepancy`       | critical | Payments and ledger differ, and both were asked again                     | 1 min  |
| `SimulationProvedWrong`      | critical | A simulation did not end as the accounting rules demand                   |        |
| `RecoveryStuck`              | critical | Automatic recovery has not finished something for 20 min                  | 2 min  |
| `OutcomeUnresolved`          | warning  | A payment with an unknown outcome has waited for an operator for 1 h      | 5 min  |
| `ReconciliationOverdue`      | warning  | No run has finished for 1 h                                               | 5 min  |
| `DemoCapacityReached`        | warning  | No room for more visitors                                                 | 5 min  |
| `DemoPreparationFails`       | warning  | A visitor did not get a workspace                                         |        |
| `DemoCleanupFails`           | warning  | Ended workspaces cannot be removed                                        | 5 min  |

What to do about each of them is in [Troubleshooting](troubleshooting.md).

## What is no alert

These are decisions and not failures:

- payments without enough money, and payments that the fraud rules refuse or hold
- requests above a quota
- failures that a simulation asked for, and inconclusive simulations
- findings that were classified as inconclusive, accepted or a test artifact

**Nothing is hidden because a simulation is involved.** A stopped service, a real difference in the ledger or a
simulation that proves something wrong is reported like everything else. A
[test](../../infrastructure/observability/prometheus/tests/alerts.yml) checks an hour full of refused payments and
simulations without a single alert.

## Fewer notifications

- If a service is down, its other alerts are left out, because they only follow from it.
- A critical alert replaces the warning with the same name.
- An alert that stays is repeated every 4 hours, or every hour if it is critical.
- The end of an alert is reported too.

## Where the limits come from

They are first assumptions for one computer with few visitors, based on the
[measurements](../performance/benchmark-results.md):

| Limit                 | Reason                                                                                         |
| --------------------- | ---------------------------------------------------------------------------------------------- |
| 2 s for P95           | The goal for payments. In the tests, P95 stayed far below it                                   |
| 100 events of lag     | The tests never had that many. A queue that grows for 5 minutes does not shrink by itself      |
| 1 min for an event    | An event is usually published within a second. Kafka can restart within a minute               |
| 20 min for recovery   | Recovery gives up after about 10 minutes, so nothing should be older                           |
| 1 h for reconciliation | A run is due every 15 minutes, so three of them have failed                                   |

On a server with more visitors, they have to be measured again.

## Checking the rules

```bash
./scripts/observability.sh check
```

It validates all files, plays prepared time series against the rules, and checks that every alert has a runbook and that
each query of a dashboard uses a documented metric. To see real alerts, stop a part of the
isolated environment, as described in [Methodology](../performance/methodology.md#failures). These pictures come from
such a test:

![A firing alert](images/alert-firing.png)

![The same alert after it was resolved](images/alert-resolved.png)
