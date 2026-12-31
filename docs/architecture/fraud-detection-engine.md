# Fraud detection engine

The fraud service assesses every payment before any money moves. It applies a small set of
configurable rules, adds up their points and returns a decision with its reasons.

**This is a simulator.** The rules and thresholds are demonstration values. They were not
derived from real fraud data, and nothing here says how well they would detect real fraud.

- [Risk scoring](risk-scoring.md): the rules, points, levels and exact boundaries
- [Fraud service API](../api/fraud-service.md)
- [Fraud service database](../database/fraud-service.md)
- Decisions: [rules](../adr/013-rule-based-fraud-detection.md),
  [synchronous assessment](../adr/014-synchronous-risk-assessment.md),
  [concurrency](../adr/015-fraud-assessment-concurrency.md)

## Responsibilities

| Service         | Role                                                                               |
| --------------- | ---------------------------------------------------------------------------------- |
| Fraud service   | Owns rules, assessments and alerts. Says what should happen to a payment           |
| Payment service | Owns the payment. Applies the decision and tells the customer                      |
| Ledger service  | Moves the money. It does not know that fraud checks exist                          |

The fraud service cannot change a payment, a balance or a ledger entry. It never calls another
service.

## A payment with fraud screening

```mermaid
sequenceDiagram
    actor C as Client
    participant P as payment-service
    participant F as fraud-service
    participant L as ledger-service

    C->>P: Create payment
    P->>P: Store payment, check accounts
    P->>F: Assess payment
    F->>F: Lock the payer's account, apply rules, store the result
    F-->>P: Score, decision and triggered rules
    P->>P: Check the answer and store it
    alt ALLOW
        P->>L: Post transfer
        L-->>P: Transaction
        P-->>C: 201 COMPLETED
    else REVIEW
        P-->>C: 202 FRAUD_REVIEW
    else BLOCK
        P-->>C: 422 PAYMENT_DECLINED
    end
```

The payment service stores the assessment ID, decision, score, level, triggered rules and time
with the payment. The decision and its consequence are stored in one transaction. A database
constraint refuses to move a payment on to the ledger without a stored `ALLOW`.

## Inside the engine

```mermaid
flowchart LR
    R["Assessment request"] --> D{"Assessed before?"}
    D -->|"Yes"| O["Return the stored assessment"]
    D -->|"No"| K["Lock the payer's account"]
    K --> S["Read the enabled rules"]
    S --> A["Read recent activity"]
    A --> E["Evaluate every rule"]
    E --> C["Calculate score, level and decision"]
    C --> W["Store assessment, results, alert and attempt"]
```

Everything from the lock to the last step is one database transaction.

### One class per rule

Each rule is a class that implements `FraudRule`, the strategy pattern. It declares three
things:

- which kind of rule it is and which thresholds it accepts,
- what it needs to know about earlier payments,
- how it compares that with the thresholds.

`FraudRuleEngine` finds the classes through Spring and refuses to start if one is missing or
exists twice. A new rule needs a new class, a type and a migration that adds its row. The
engine itself stays the same. Rules do not read the database. They describe the figures they
need, and one statement reads all of them.

Every enabled rule is evaluated, even if the first one already blocks the payment. The stored
result therefore always shows the whole picture.

### Configuration

Points, thresholds and whether a rule is enabled are stored in the database. A configuration
consists of plain values with fixed names, never of expressions, and invalid ones are refused:

```json
{ "maximumAttempts": 5, "windowSeconds": 60 }
```

### Rule versions

Every change adds a version with a reason, and old versions cannot be changed. The set of
rules has a version of its own, which grows with each change to any rule. An assessment stores
the version of each rule and that of the set. It can be explained later, even if the rules
have changed since.

A change applies to the next assessment. Assessments that already exist stay as they are, and
repeating the request for one returns it unchanged. An assessment never mixes old and new
rules, because it reads all of them in one statement.

Rules can be changed only if the service runs with the `local` profile. Without it, the
endpoint does not exist, because there is no login yet that could protect it.

## What the engine remembers

`payment_activity` has one row for each payment. Two sources fill in different columns:

| Source                      | Provides                                 | Used by                                       |
| --------------------------- | ---------------------------------------- | --------------------------------------------- |
| The assessment itself       | Time, amount and recipient of an attempt | Velocity, volume and beneficiary rules        |
| Payment events from Kafka   | How the payment ended                    | The rule about repeated failures              |

**Velocity does not depend on Kafka.** The attempt is stored in the transaction of the
assessment, so the next assessment always sees it, even if Kafka is down.

**Failures do depend on Kafka.** They normally arrive within a few seconds. A payment that is
assessed before the event arrives is judged without it. This rule is therefore a delayed
signal, and it cannot stop a quick series of failing payments.

### Attempts, not settled money

A payment counts as an attempt as soon as it is assessed, whatever happens to it afterwards.
Blocked and held payments count too. An account that tries $12,000 again and again builds up
volume, although no money moves. Volume in this service therefore means *attempted* volume.
Only the ledger knows what was settled.

### Which failures count

Only refusals that say something about the payer's behaviour: `INSUFFICIENT_FUNDS`,
`ACCOUNT_NOT_FOUND`, `LEDGER_ACCOUNT_NOT_FOUND`, `ACCOUNT_FROZEN`, `CURRENCY_MISMATCH` and
`BALANCE_LIMIT_EXCEEDED`. These do not count:

- Outages, such as `LEDGER_SERVICE_UNAVAILABLE`. They are not the payer's doing.
- `PAYMENT_DECLINED`. A block must not make the next payment look worse.
- Open outcomes, such as `PAYMENT_MANUAL_REVIEW`.

### Payments without an assessment

Payments from before fraud detection was introduced were never assessed. Events about them are
recorded, but they do not count as attempts. The volume and velocity of an account therefore
start at zero with its first assessment, and older payments are not estimated. Payments that
never published an event are unknown to the fraud service.

### Events

The service reads `payengine.payment.events.v1` in its own consumer group, `fraud-service`, so
it does not affect the notification service. Delivery is at least once. The event ID and the
outcome are committed together, so a repeated event changes nothing. The first outcome of a
payment stays. An outcome that arrives late counts for the time at which it happened. See
[Event delivery guarantees](event-delivery-guarantees.md#the-fraud-service).

## Asking twice

A payment is assessed once. The payment ID identifies the request:

| Request                                    | Answer                                            |
| ------------------------------------------ | ------------------------------------------------- |
| Same payment, same details                 | The stored assessment. It does not count again    |
| Same payment, other details                | `409 ASSESSMENT_CONFLICT`                         |
| Several identical requests at once         | One assessment, which all of them receive         |
| Same payment after a restart               | The stored assessment                             |

So if an answer is lost, the payment service simply asks again.

## Payments at the same moment

Twenty payments from one account may arrive together. If each looked for earlier payments
before any was stored, all would pass. Assessments of the same payer therefore take turns: each
locks a row for that account and sees everything the previous one stored. With the default
rules, exactly five of twenty small payments are allowed. Different payers do not wait for each
other. [ADR 015](../adr/015-fraud-assessment-concurrency.md) compares the alternatives.

An assessment waits at most two seconds for the lock. After that the service answers
`503 FRAUD_SERVICE_BUSY`, and the payment is tried again later.

## When the fraud service is unavailable

A payment is **never** sent without an approval. It waits:

```mermaid
stateDiagram-v2
    VALIDATING --> PROCESSING: ALLOW
    VALIDATING --> REJECTED: BLOCK
    VALIDATING --> FRAUD_REVIEW: REVIEW
    VALIDATING --> RETRY_SCHEDULED: No answer
    RETRY_SCHEDULED --> VALIDATING: Retry is due
    VALIDATING --> FRAUD_REVIEW: No answer after the last attempt
```

| Situation                                      | What happens                                                      |
| ---------------------------------------------- | ----------------------------------------------------------------- |
| Unreachable, timeout, error or unusable answer | `202` with `RETRY_SCHEDULED`. Recovery asks again with the same payment ID |
| All attempts used up                           | `FRAUD_REVIEW` with `FRAUD_SCREENING_UNAVAILABLE`                 |
| The service refuses the request itself         | `FRAUD_REVIEW` with `FRAUD_SCREENING_FAILED`, because repeating it cannot help |
| Payment was approved but not yet posted        | Continues with the stored approval                                |
| Transfer was sent, and its outcome is unknown  | [Ledger recovery](payment-recovery.md) continues without the fraud service |
| Refund                                         | Not affected. Refunds are not screened                            |

An outage is never reported as a rejection or as insufficient funds.

### Payments from before the introduction

Payments that had not reached the ledger yet are screened like new ones. Those that may already
have been sent are marked as exempt by the migration, because a decision would come too late.
They finish through ledger recovery. The running service cannot set that mark.

## Held payments

`FRAUD_REVIEW` means that the payment is held and that certainly no money moved. It differs
from `MANUAL_REVIEW`, where the ledger's outcome is unknown.

| Reason                        | Has an assessment | Has an alert |
| ----------------------------- | ----------------- | ------------ |
| `FRAUD_REVIEW_REQUIRED`       | Yes               | Yes          |
| `FRAUD_SCREENING_UNAVAILABLE` | No                | No           |
| `FRAUD_SCREENING_FAILED`      | No                | No           |

Held payments stay held until an operator [decides about them](manual-review.md#held-payments).
Approving does not change the assessment, and a `BLOCK` can never be approved. A payment without an
assessment is assessed again first. Nothing releases a payment automatically.

Every `REVIEW` and `BLOCK` creates one alert with the status `OPEN`, in the transaction of the
assessment.

## What customers see

The customer learns that the payment was declined or is being reviewed, and that no money moved.
The payment API, the events and the notifications contain neither the score nor the rules.
Someone who knew the limits could stay just below them.

The fraud service's own API shows all of it. The [gateway](../api/api-gateway.md) passes on only the
statistics and the alerts, for the demonstration dashboard. Alerts name the triggered rules and their
points, but no limits. Rules and full assessments are not reachable through it. Before real customers use
the gateway, the alerts have to be restricted to analysts too.

## Metrics

Available at `/actuator/metrics/{name}` and counted since the service started:

| Service | Name                                     | Tag        | Meaning                                           |
| ------- | ---------------------------------------- | ---------- | ------------------------------------------------- |
| Fraud   | `payengine.fraud.assessments`            | `decision` | New assessments and their duration                |
| Fraud   | `payengine.fraud.assessments.replayed`   |            | Requests answered with a stored assessment        |
| Fraud   | `payengine.fraud.rules.triggered`        | `rule`     | How often each rule was triggered                 |
| Fraud   | `payengine.fraud.events.consumed`        | `outcome`  | Payment events handled                            |
| Fraud   | `payengine.fraud.events.duplicates`      |            | Repeated events that were recognised              |
| Fraud   | `payengine.fraud.events.dead.lettered`   | `reason`   | Events moved to the dead-letter topic             |
| Payment | `payengine.payments.fraud.calls`         | `outcome`  | Requests to the fraud service and their duration  |

No metric has a label with an ID or an amount.

## Limitations

- The rules look at one paying account at a time. They do not connect accounts of one customer
  or recognise devices, locations or patterns.
- Assessments of one very active account wait for each other.
- `payment_activity`, `account_locks` and `processed_events` grow without a limit.
- An attempt counts even if the payment later fails for a technical reason.
- Every payment needs the fraud service, so an outage delays all new payments.
- An `ALLOW` does not expire. A payment that waits a long time for the ledger is not assessed
  again.
