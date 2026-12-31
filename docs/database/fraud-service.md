# Fraud service database

The fraud service owns the `fraud_db` PostgreSQL database. No other service may connect to it.
See [ADR 003](../adr/003-service-database-ownership.md) for the reasons.

## Tables

```mermaid
erDiagram
    fraud_rules ||--|{ fraud_rule_versions : "has versions"
    fraud_rules ||--o{ risk_assessment_results : "produced"
    risk_assessments ||--o{ risk_assessment_results : "consists of"
    risk_assessments ||--o| fraud_alerts : "may raise"

    fraud_ruleset {
        smallint id PK "always 1"
        integer version
        timestamptz updated_at
    }

    fraud_rules {
        uuid id PK
        varchar rule_code UK
        varchar name
        varchar description
        boolean enabled
        integer current_version
        timestamptz created_at
        timestamptz updated_at
        bigint version
    }

    fraud_rule_versions {
        uuid id PK
        uuid rule_id FK
        integer version_number
        integer ruleset_version
        jsonb configuration
        integer risk_points
        boolean hard_block
        boolean enabled
        varchar change_reason
        timestamptz created_at
    }

    risk_assessments {
        uuid id PK
        uuid payment_id UK
        uuid source_account_id
        uuid destination_account_id
        numeric amount
        varchar currency
        varchar request_fingerprint
        integer risk_score
        varchar risk_level
        varchar decision
        boolean hard_blocked
        varchar explanation
        integer ruleset_version
        timestamptz assessment_timestamp
        varchar correlation_id
    }

    risk_assessment_results {
        uuid id PK
        uuid assessment_id FK
        varchar rule_code FK
        integer rule_version
        boolean triggered
        integer risk_points
        numeric evaluated_value
        numeric configured_threshold
        varchar explanation
    }

    fraud_alerts {
        uuid id PK
        uuid assessment_id FK, UK
        uuid payment_id UK
        uuid account_id
        varchar severity
        integer risk_score
        varchar status "OPEN"
        varchar reason
        timestamptz created_at
    }

    payment_activity {
        uuid payment_id PK
        uuid source_account_id
        uuid destination_account_id
        numeric amount
        varchar currency
        timestamptz assessed_at "null if never assessed"
        varchar outcome "null until known"
        varchar outcome_reason
        timestamptz outcome_at
        boolean qualifying_failure
    }

    account_locks {
        uuid account_id PK
        timestamptz created_at
    }

    processed_events {
        varchar consumer_name PK
        uuid event_id PK
        varchar event_type
        uuid aggregate_id
        bigint aggregate_sequence
        timestamptz processed_at
    }
```

Payments and accounts belong to other services, so their IDs have no foreign keys.

- `fraud_ruleset` has a single row. Its version grows with each change to any rule, and locking
  it makes changes take turns.
- `payment_activity` has one row per payment. The assessment and the payment's events fill in
  different columns, in whichever order they arrive. See
  [What the engine remembers](../architecture/fraud-detection-engine.md#what-the-engine-remembers).
- `account_locks` holds no information. Its rows exist to be locked during an assessment.

## Workspaces

`workspace_id` is part of the assessments, results, alerts, activity, locks and processed events. A payment counts for
the rules only in its own workspace. The rules themselves, their versions and `fraud_ruleset` are the same for
everybody and have none.

[Workspaces in the databases](workspaces.md) describes what all six databases have in common.

## Rules enforced by the database

| Rule                                                       | Enforced by                                          |
| ---------------------------------------------------------- | ---------------------------------------------------- |
| A payment is assessed once and has at most one alert       | `uq_risk_assessments_payment_id`, `uq_fraud_alerts_payment_id` |
| Score, level and decision match                            | `ck_risk_assessments_decision`                       |
| A payment that was blocked by one rule alone scores 100    | `ck_risk_assessments_hard_block`                     |
| Each rule appears once in an assessment                    | `uq_risk_assessment_results_rule`                    |
| A rule that was not triggered has no points                | `ck_risk_assessment_results_points`                  |
| Assessments, results and rule versions never change        | Triggers that reject `UPDATE`, `DELETE` and `TRUNCATE` |
| A rule's current version exists and agrees with it         | `fk_fraud_rules_current_version`, checked at commit  |
| An event is processed once                                 | Primary key of `processed_events`                    |
| Only a rejected or failed payment is a failure that counts | `ck_payment_activity_failure`                        |

## Logins

| Login           | Used for            | Rights                                                                |
| --------------- | ------------------- | --------------------------------------------------------------------- |
| `fraud_owner`   | Flyway migrations   | Owns the database and its tables                                      |
| `fraud_service` | Running the service | Read, insert, and update a few columns that must change               |

The running service can switch a rule to a new version and complete a payment's activity. It
cannot add or delete rules, change an assessment or an alert, or delete anything.

## Indexes

| Index                                | Supports                                                      |
| ------------------------------------ | ------------------------------------------------------------- |
| `ix_payment_activity_attempts`       | Attempts, volume and recipients of one account in a time window. It contains all needed columns, so the table itself need not be read |
| `ix_payment_activity_failures`       | Recent failures of one account; only failures that count      |
| `ix_risk_assessments_time`           | Statistics for a period                                       |
| `ix_risk_assessment_results_triggered` | The most triggered rules, and alerts by rule                |
| `ix_fraud_alerts_created`, `ix_fraud_alerts_account` | All alerts and those of one account, newest first |

Each figure about an account's past has its own small query on one of the first two indexes. All
of them are sent as a single statement.

## Inspect the local database

Show the latest assessments:

```bash
docker compose exec postgres sh -c 'PGOPTIONS="-c payengine.workspace=ALL" psql -U "$FRAUD_DB_USER" -d "$FRAUD_DB_NAME" -c "SELECT assessment_timestamp, amount, risk_score, decision FROM risk_assessments ORDER BY assessment_timestamp DESC LIMIT 10"'
```

## Schema changes

Flyway applies the scripts in
[`db/migration`](../../services/fraud-service/src/main/resources/db/migration)
when the service starts. Add a new script for every change and never edit one that has been
applied. The first script also adds the demonstration rules. It runs once, so restarting the
service never resets a rule that was changed.
