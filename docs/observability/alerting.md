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
| `GatewayOverloaded`          | warning  | The gateway refused more than 20 requests in 5 min because of too many others | 2 min |
| `DiskSpaceLow`               | warning  | Less than 15 % of the disk is free                                        | 10 min |
| `DiskSpaceLow`               | critical | Less than 5 % of the disk is free                                         | 1 min  |
| `DiskFillsUp`                | warning  | At the speed of the last 6 h, the disk is full within 3 days              | 1 h    |
| `DataGrows`                  | warning  | PostgreSQL or Kafka uses more than a quarter of the disk                  | 30 min |
| `BackupMissing`              | warning  | No backup from the last 26 h, where backups are expected                  | 30 min |
| `BackupFailed`               | warning  | The last backup was not finished                                          |        |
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

## Sending alerts somewhere

By default, **nothing leaves the computer**: a small container writes each notification to its log. A containerized
deployment can also send them to a webhook, for example of a chat or a service that wakes somebody up.

1. Write the address, and nothing else, into the file `alert-webhook-url` next to `settings.env`. It must begin with
   `https://`. Whoever knows such an address can use it, so it is never a setting, never in Git and never in a log:

   ```bash
   read -rs address
   rm -f .deploy/alert-webhook-url
   (umask 077 && printf '%s' "$address" > .deploy/alert-webhook-url)
   ```

2. Set `ALERT_DELIVERY=webhook` in `settings.env`.
3. Start the monitoring again: `./scripts/deploy-local.sh start monitoring`.

Alertmanager then sends its [usual JSON](https://prometheus.io/docs/alerting/latest/configuration/#webhook_config): name,
severity, service, summary and runbook of each alert, and later that it is over. Alerts are made from metrics, and those
never contain anything about a visitor, an account or a payment. Grouping and repetition are the same as for the log, and
at most 20 alerts are in one message.

Services with a format of their own, such as Slack, Discord or e-mail, need another entry in
[alertmanager-webhook.yml](../../infrastructure/observability/alertmanager/alertmanager-webhook.yml). Alertmanager
supports them directly, and reads their passwords from files as well.

The [monitoring test](../../infrastructure/deploy/tests/test_monitoring.py) sends an alert and its end to a temporary
receiver on the same computer. No message has been sent to a real service so far.

## Where the limits come from

They are first assumptions for one computer with few visitors, based on the
[measurements](../performance/benchmark-results.md):

| Limit                 | Reason                                                                                         |
| --------------------- | ---------------------------------------------------------------------------------------------- |
| 2 s for P95           | The goal for payments. In the tests, P95 stayed far below it                                   |
| 100 events of lag     | The tests never had that many. A queue that grows for 5 minutes does not shrink by itself      |
| 1 min for an event    | An event is usually published within a second. Kafka can restart within a minute               |
| 20 min for recovery   | Recovery gives up after about 10 minutes, so nothing should be older                           |
| 15 % and 5 % of the disk | PostgreSQL needs room for its own maintenance. `DISK_WARNING_PERCENT` and `DISK_CRITICAL_PERCENT` change them |
| 26 h for a backup     | One each day, and two hours for a late one                                                     |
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
