# Metrics

Every service offers its metrics at `/actuator/prometheus`. Prometheus reads them every 15 seconds.

## What a number means, and what it does not

**No metric is a balance.** Only the [ledger](../architecture/double-entry-accounting.md) says how much money was moved.

- **Counters start at zero when a service restarts.** Prometheus recognises that, so rates stay right. The value itself
  is only a count since the start.
- **A success is counted after its transaction was committed.** If the process stops between both, one success is
  missing. Nothing is ever counted that did not happen.
- **Three things are counted separately.** One payment can cause several requests, has several changes of its status, and
  finishes once:

  | Question                            | Metric                                                                     |
  | ----------------------------------- | -------------------------------------------------------------------------- |
  | How many requests arrived?          | `payengine_gateway_requests_seconds_count`                                 |
  | How often was a request repeated?   | `payengine_idempotency_replays_total`                                      |
  | How often did the status change?    | `payengine_payments_status_changes_total`                                  |
  | How many payments were finished?    | `payengine_payments_duration_seconds_count`                                |

- **A value that is not known is missing.** It is never reported as zero. For example, `payengine_wallets_pending`
  disappears while the database cannot be reached, and `payengine_metrics_sampling_failures_total` grows.
- **Values from a database are up to 15 seconds old.** A service asks for them in the background, so that reading the
  metrics never causes a query.
- **Percentiles are estimates.** They are calculated from fixed buckets, and can be off by the width of a bucket.

## Labels

Only values from a short, fixed list are labels: a status, a reason, a scenario, a rule. IDs, references, keys, email
addresses, IP addresses, text of errors and addresses with IDs are never labels. Traces and logs are for those.

`controlled_failure="true"` marks payments whose failure was asked for in the
[Simulation Lab](../architecture/simulation-lab.md). `execution="CONTROLLED_FAILURE"` marks such simulations. Everything
else that fails was not planned.

## PayEngine's own metrics

Prometheus adds the label `service` to each of them. Durations are histograms with the endings `_count`, `_sum` and
`_bucket`.

### Payments and refunds

| Metric                                             | Labels                                  | Meaning                                                |
| -------------------------------------------------- | --------------------------------------- | ------------------------------------------------------ |
| `payengine_payments_status_changes_total`          | `status`, `controlled_failure`          | Committed changes to a status                          |
| `payengine_payments_duration_seconds`              | `status`, `path`, `controlled_failure`  | From the request to the final status. `path` is `DIRECT`, `RECOVERED` or `REVIEWED` |
| `payengine_refunds_status_changes_total`, `payengine_refunds_duration_seconds` | the same    | The same for refunds                                   |
| `payengine_payments_requests_refused_total`        | `code`                                  | Requests that were not accepted                        |
| `payengine_idempotency_replays_total`              | `operation`                             | Repeated requests that had no effect                   |
| `payengine_payments_fraud_calls_seconds`           | `outcome`                               | Requests for a fraud assessment                        |
| `payengine_recovery_attempts_total`                | `type`                                  | Work that a recovery worker took up                    |
| `payengine_recovery_unresolved`                    | `type`, `state`                         | Payments and refunds without a final status            |
| `payengine_recovery_unresolved_oldest_age_seconds` | `type`, `state`                         | Age of the oldest of them                              |

`state` separates what has to be handled differently: `AUTOMATIC` continues by itself, `FRAUD_REVIEW` waits for a
decision, and `MANUAL_REVIEW` has an unknown outcome.

### Ledger and wallets

| Metric                                         | Labels    | Meaning                                                          |
| ---------------------------------------------- | --------- | ---------------------------------------------------------------- |
| `payengine_ledger_postings_seconds`            | `type`    | Committed postings, including repetitions after contention       |
| `payengine_ledger_postings_contention_total`   |           | Transactions that were repeated because of contention            |
| `payengine_ledger_postings_replayed_total`     |           | Requests that were answered with an earlier posting              |
| `payengine_ledger_requests_refused_total`      | `code`    | For example `INSUFFICIENT_FUNDS`                                 |
| `payengine_ledger_integrity_checks_total`      | `result`  | Checks of a whole journal against its balances                   |
| `payengine_wallets_pending`, `payengine_wallets_pending_age_seconds` | | Accounts without a wallet, and the wait of the oldest     |
| `payengine_wallets_attempts_total`             | `outcome` | Attempts to open a wallet                                        |

### Fraud and reconciliation

| Metric                                              | Labels            | Meaning                                                    |
| --------------------------------------------------- | ----------------- | ---------------------------------------------------------- |
| `payengine_fraud_assessments_seconds`               | `decision`        | New assessments, including the wait for the account        |
| `payengine_fraud_assessments_failed_total`          | `reason`          | Requests without a result                                  |
| `payengine_fraud_assessments_replayed_total`        |                   | Requests that got an earlier assessment                    |
| `payengine_fraud_rules_triggered_total`             | `rule`            | Assessments in which a rule was triggered                  |
| `payengine_reconciliation_findings`                 | `category`        | Findings that were not resolved. Only `FINANCIAL_DISCREPANCY` is an error |
| `payengine_reconciliation_discrepancies_confirmed_total` | `type`       | New findings, and returned ones                            |
| `payengine_reconciliation_cases_open`               |                   | Cases that wait for somebody                               |
| `payengine_reconciliation_runs_seconds`             | `type`, `status`, `result` | Finished runs. `PARTIAL` proves nothing about the rest |
| `payengine_reconciliation_last_success_seconds`     |                   | When a run last examined everything in its scope           |
| `payengine_reconciliation_queue_pending`, `payengine_reconciliation_queue_overdue_seconds` | | Records that wait for their verification |
| `payengine_reconciliation_records_examined_total`   | `source`          | Records that runs compared                                 |
| `payengine_operator_access_denied_total`            | `reason`          | Refused access to operator functions                       |
| `payengine_operator_actions_total`                  | `type`, `outcome` | What operators did, and what was refused                   |

### Events

| Metric                                      | Labels             | Meaning                                                         |
| ------------------------------------------- | ------------------ | --------------------------------------------------------------- |
| `payengine_outbox_pending`                  |                    | Events that wait to be published                                |
| `payengine_outbox_oldest_age_seconds`       |                    | How long the oldest one that is due has waited                  |
| `payengine_outbox_failed`                   |                    | Events that were given up                                       |
| `payengine_outbox_publication_seconds`      |                    | How long Kafka took to acknowledge                              |
| `payengine_outbox_published_total`, `payengine_outbox_retries_total`, `payengine_outbox_failures_total` | | Results of publication |
| `payengine_events_delay_seconds`            | `source`           | From a change until the event about it was handled              |
| `payengine_{fraud,notifications,reconciliation}_events_dead_lettered_total` | `reason` | Events that were put aside                      |
| `payengine_{fraud,notifications,reconciliation}_events_duplicates_total`    |  | Repeated events without an effect                       |
| `kafka_consumer_fetch_manager_records_lag`  | `topic`, `partition` | Published events that were not read yet                        |

### Gateway, visitors and simulations

| Metric                                        | Labels                           | Meaning                                              |
| --------------------------------------------- | -------------------------------- | ---------------------------------------------------- |
| `payengine_gateway_requests_seconds`          | `category`, `status`             | Requests by the kind of their quota                  |
| `payengine_gateway_requests_active`           |                                  | Requests at this moment                              |
| `payengine_gateway_downstream_failures_total` | `target`, `reason`               | Services that did not answer                         |
| `payengine_gateway_errors_total`              | `code`                           | Requests that the gateway itself refused, by reason  |
| `payengine_gateway_rate_limited_total`        | `category`                       | Requests above a quota                               |
| `payengine_gateway_circuit_opened_total`      | `target`                         | How often requests to a service were suspended       |
| `payengine_gateway_sessions_total`            | `event`                          | Started and ended sessions                           |
| `payengine_redis_operations_seconds`          | `operation`                      | What the gateway asks Redis for, as it experiences it |
| `payengine_redis_available`, `payengine_redis_memory_used_bytes`, `payengine_redis_clients` | | State of Redis      |
| `payengine_demo_workspaces_active`, `payengine_demo_workspaces_stored`, `payengine_demo_workspaces_limit` | `state`, `kind` | Capacity of the demo |
| `payengine_demo_workspaces_ended_total`       | `reason`                         | Why workspaces ended                                 |
| `payengine_demo_workspaces_refused_total`     |                                  | Visitors who did not get one                         |
| `payengine_demo_preparation_seconds`          | `outcome`                        | Until a workspace is ready                           |
| `payengine_demo_cleanup_total`                | `outcome`                        | Removal of ended workspaces                          |
| `payengine_simulations_duration_seconds`      | `scenario`, `execution`, `result` | Finished simulations                                |
| `payengine_simulations_requested_total`, `payengine_simulations_refused_total` | `scenario`, `code` | Accepted and refused requests for a simulation |
| `payengine_simulations_unfinished`, `payengine_simulations_limit` | `state`      | Simulations at this moment                           |

### Database

Each service asks PostgreSQL about its own database, with its own restricted login. No exporter with more rights is
needed.

| Metric                                                            | Meaning                                                     |
| ----------------------------------------------------------------- | ----------------------------------------------------------- |
| `payengine_database_committed`, `payengine_database_rolled_back`  | Transactions since PostgreSQL's statistics were reset       |
| `payengine_database_deadlocks`                                    | Transactions that PostgreSQL ended                          |
| `payengine_database_sessions`                                     | Connections of all clients                                  |
| `payengine_database_lock_waits`                                   | Statements of this service that wait for a lock             |
| `payengine_database_size_bytes`                                   | Size of the database on the disk                            |

A database that the application rejects on purpose also rolls back: a request without enough money is one example.

### Storage and backups

| Metric                                            | Meaning                                                                         |
| ------------------------------------------------- | ------------------------------------------------------------------------------- |
| `payengine_events_storage_bytes`                  | Size of all topics on Kafka's disk. The reconciliation service asks Kafka       |
| `payengine_backup_last_success_timestamp_seconds` | When the newest backup was taken, or 0 if a release runs without any            |
| `payengine_backup_last_test_timestamp_seconds`    | When a backup was last restored into a temporary database, or 0                 |
| `payengine_backup_last_attempt_failed`            | 1 from a failed backup until the next successful one                            |
| `payengine_backup_stored_bytes`                   | Size of all backups                                                             |
| `payengine_disk_free_limit_ratio`                 | The limits of this deployment for the alert `DiskSpaceLow`, by `severity`       |

A backup is a program that ends after a few seconds, so nobody could ask it. `./scripts/backup.sh` leaves the last five in
a file, which the container `alert-receiver` shows to Prometheus. They exist only for a deployment.

The free space itself (`disk_free_bytes`) comes from Micrometer. Each container sees the disk of the whole computer.

## Metrics of the libraries

Spring Boot and Micrometer already measure HTTP (`http_server_requests_seconds`, `http_client_requests_seconds`), the
connection pools (`hikaricp_*`), Java (`jvm_*`, `process_*`), Tomcat's threads and the handling of events
(`spring_kafka_listener_seconds`). They are not measured a second time.

Two things are left out on purpose:

- **Most of Kafka's client metrics.** There are hundreds of them. `MeterRules` in `libs/observability` names the few that
  are kept.
- **The memory of a process on a Mac.** Java can report it on Linux only. `ps` and `performance/measure.py` can.

The memory of Kafka's broker, and the processor and memory of PostgreSQL and Redis, are not in Prometheus either. An
exporter for each of them would need more memory than it is worth here. `docker stats` shows them.

## Adding a metric

1. Decide which question it answers, and whether something already does.
2. Choose labels with a fixed list of values.
3. Count after the commit, with `Committed.count`.
4. Register all combinations that an alert depends on when the service starts. Prometheus cannot see that a counter has
   grown if its first value is 1.
5. Use `SampledGauges` for a value from a database.
