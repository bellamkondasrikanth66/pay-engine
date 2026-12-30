# Risk scoring

Each payment gets a score from 0 to 100. The score decides the risk level, and the level
decides what happens to the payment. The same payment with the same history and rules always
gets the same score.

The values on this page are **demonstration defaults** of a simulator. They are not based on
real fraud data.

## Rules

| Rule                         | Triggered if                                                    | Points |
| ---------------------------- | --------------------------------------------------------------- | ------ |
| `HIGH_TRANSACTION_AMOUNT`    | The amount is $5,000 or more                                     | 50     |
| `HARD_TRANSACTION_LIMIT`     | The amount is $10,000 or more. Blocks the payment on its own    | 100    |
| `EXCESSIVE_PAYMENT_VELOCITY` | More than 5 attempts within 60 seconds                          | 50     |
| `HIGH_ROLLING_VOLUME`        | More than $15,000 attempted within 24 hours                     | 50     |
| `MULTIPLE_BENEFICIARIES`     | More than 5 different recipients within 10 minutes              | 40     |
| `REPEATED_PAYMENT_FAILURES`  | At least 3 [failures that count](fraud-detection-engine.md#which-failures-count) within 10 minutes | 40 |

All of them look at the account that pays. The first five include the payment that is being
assessed. So the sixth attempt within a minute triggers the velocity rule, not the seventh.

## Score and decision

1. Add up the points of all triggered rules.
2. Limit the sum to 100.
3. If a rule that blocks on its own was triggered, the score is 100.

| Score     | Level    | Decision | Payment                         | Alert |
| --------- | -------- | -------- | ------------------------------- | ----- |
| 0 to 39   | `LOW`    | `ALLOW`  | Continues to the ledger         | No    |
| 40 to 79  | `MEDIUM` | `REVIEW` | Held in `FRAUD_REVIEW`          | Yes   |
| 80 to 100 | `HIGH`   | `BLOCK`  | Rejected with `PAYMENT_DECLINED` | Yes   |

A database constraint makes sure that score, level and decision always match.

### Examples

| Payment                                             | Triggered                            | Score | Decision |
| --------------------------------------------------- | ------------------------------------ | ----- | -------- |
| $200                                                | None                                 | 0     | `ALLOW`  |
| $4,999.99                                           | None                                 | 0     | `ALLOW`  |
| $5,000                                              | High amount                          | 50    | `REVIEW` |
| $12,000                                             | High amount and hard limit           | 100   | `BLOCK`  |
| Sixth $10 payment in a minute to the same recipient | Velocity                             | 50    | `REVIEW` |
| Sixth $10 payment in a minute, each to someone else | Velocity and beneficiaries           | 90    | `BLOCK`  |
| $6,000 after $10,000 attempted on the same day      | High amount and volume               | 100   | `BLOCK`  |

With the defaults, every single rule is enough to hold a payment. Two together are always
enough to block it.

## Time windows

A window ends at the moment of the assessment. Something that happened **exactly** one window
ago is no longer in it. With a window of 60 seconds:

| An earlier attempt happened | Counts |
| --------------------------- | ------ |
| 59.999999 seconds ago       | Yes    |
| 60 seconds ago              | No     |

Times come from the clock of the fraud service and are read after the account was locked, so
they follow the order of the assessments. Failures count from the time at which the payment
ended, not from when the event arrived.

## Explanations

An assessment stores a result for every enabled rule, whether or not it was triggered: the value
that was measured, the threshold, the points and a sentence. For example:

```json
{
  "ruleCode": "HIGH_TRANSACTION_AMOUNT",
  "ruleVersion": 1,
  "triggered": true,
  "riskPoints": 50,
  "evaluatedValue": 6000.00,
  "configuredThreshold": 5000.00
}
```

These are meant for the people who operate the system. Customers do not see them.
