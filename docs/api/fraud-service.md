# Fraud service API

The fraud service assesses payments and explains its decisions. It uses demonstration rules and
is part of a simulator. See
[Fraud detection engine](../architecture/fraud-detection-engine.md) for how it works.

- **Base URL:** `http://localhost:8084`
- **Swagger UI:** <http://localhost:8084/swagger-ui.html>
- **OpenAPI:** <http://localhost:8084/v3/api-docs>

| Method  | Path                                               | Purpose                                  |
| ------- | -------------------------------------------------- | ---------------------------------------- |
| `POST`  | `/internal/v1/fraud/assessments`                   | Assess a payment. For the payment service only |
| `GET`   | `/api/v1/fraud/assessments/{id}`                   | Get an assessment                        |
| `GET`   | `/api/v1/fraud/payments/{paymentId}/assessment`    | Get the assessment of a payment          |
| `GET`   | `/api/v1/fraud/alerts`                             | Search alerts                            |
| `GET`   | `/api/v1/fraud/alerts/{id}`                        | Get an alert                             |
| `GET`   | `/api/v1/fraud/rules`                              | List the rules                           |
| `GET`   | `/api/v1/fraud/rules/{id}`                         | Get a rule with all its versions         |
| `PATCH` | `/api/v1/fraud/rules/{id}`                         | Change a rule. Only with the `local` profile |
| `GET`   | `/api/v1/fraud/summary`                            | Calculate statistics                     |

Each request needs the [secret of a service that may use the endpoint](../adr/027-authenticated-service-calls.md). In local
development, requests from the same computer are accepted without one (`LOCAL_DEVELOPMENT_ACCESS=true`).
It is made for operators: its answers contain thresholds and reasons that customers must not see. The payment service
[approves or rejects held payments](operator-review.md).

## Try it

Start the account, ledger, payment and fraud services as described in the
[README](../../README.md#getting-started). Then follow the
[payment guide](payment-service.md#try-it) up to and including *Pay*, and continue in the same
shell.

### Read an assessment

```bash
FRAUD=http://localhost:8084/api/v1/fraud

curl -s "$FRAUD/payments/$PAYMENT_ID/assessment" | jq
```

The answer lists every rule. Here, only the first result is shown:

```json
{
  "id": "5b8f5e0e-6a56-4e0f-9f0b-0f6c0d5f0c11",
  "paymentId": "a4163029-84d7-40d9-87d8-2ff1bc58f4e0",
  "sourceAccountId": "29c2b9ad-f251-457c-8912-faa5583060cd",
  "destinationAccountId": "63064dd2-07e5-4cdf-99d8-3dfbcc1c5740",
  "amount": 200.00,
  "currency": "USD",
  "riskScore": 0,
  "riskLevel": "LOW",
  "decision": "ALLOW",
  "hardBlocked": false,
  "explanation": "Score 0 is LOW risk, so the decision is ALLOW. No rule was triggered.",
  "rulesetVersion": 1,
  "assessedAt": "2026-12-30T01:34:10.521340Z",
  "results": [
    {
      "ruleCode": "EXCESSIVE_PAYMENT_VELOCITY",
      "ruleVersion": 1,
      "triggered": false,
      "riskPoints": 0,
      "evaluatedValue": 1,
      "configuredThreshold": 5,
      "explanation": "The account made 1 of at most 5 payment attempts within 60 seconds."
    }
  ]
}
```

### Hold and block a payment

Payments are screened before the balance is checked, so the payer needs no money for this. Carol
is new because earlier attempts would add to the score:

```bash
CAROL=$(open_account Carol)

pay() {
  curl -s -X POST "$PAYMENTS/payments" -H 'Content-Type: application/json' -H "Idempotency-Key: $(uuidgen)" \
    -d "{\"sourceAccountId\": \"$CAROL\", \"destinationAccountId\": \"$BOB\", \"amount\": $1, \"currency\": \"USD\"}"
}

pay 6000 | jq '{status, failureCode, failureReason}'
pay 12000 | jq '{status, code, detail}'
```

```json
{
  "status": "FRAUD_REVIEW",
  "failureCode": "FRAUD_REVIEW_REQUIRED",
  "failureReason": "The payment is held for review. No money was moved."
}
{
  "status": 422,
  "code": "PAYMENT_DECLINED",
  "detail": "The payment was declined. No money was moved."
}
```

### Search alerts

```bash
curl -s "$FRAUD/alerts?accountId=$CAROL" | jq '.content[] | {severity, riskScore, status, reason}'
curl -s "$FRAUD/alerts?decision=BLOCK&ruleCode=HARD_TRANSACTION_LIMIT&sort=riskScore,desc&size=5" | jq '.totalElements'
```

| Parameter    | Default          | Rules                                                          |
| ------------ | ---------------- | -------------------------------------------------------------- |
| `paymentId`  | None             | The alert about one payment                                    |
| `accountId`  | None             | Alerts about payments from this account                        |
| `riskLevel`  | None             | `MEDIUM` or `HIGH`                                             |
| `decision`   | None             | `REVIEW` or `BLOCK`                                            |
| `ruleCode`   | None             | Alerts to which this rule contributed                          |
| `from`, `to` | None             | Creation time in ISO 8601; `from` is included and `to` is not  |
| `page`       | `0`              | 0 to 1,000,000                                                 |
| `size`       | `20`             | 1 to 100                                                       |
| `sort`       | `createdAt,desc` | `createdAt` or `riskScore`, optionally with `,asc` or `,desc`  |

Filters are combined. Alerts with equal sort values are ordered by ID.

### Statistics

```bash
curl -s "$FRAUD/summary" | jq
```

`from` and `to` are optional and refer to when a payment was assessed. `attemptedAmountBlocked`
and `attemptedAmountHeld` are the sums of what customers tried to send. **They are not prevented
losses**, because nobody knows whether those payments were fraudulent.

### Change a rule

This endpoint exists only if the service was started with the `local` profile. Stop it and start
it again like this:

```sh
set -a; source .env; set +a
SPRING_PROFILES_ACTIVE=local ./mvnw -pl services/fraud-service -am spring-boot:run
```

Then lower a threshold and look at the versions:

```bash
RULE=$(curl -s "$FRAUD/rules" | jq -r '.[] | select(.ruleCode == "HIGH_TRANSACTION_AMOUNT") | .id')
VERSION=$(curl -s "$FRAUD/rules/$RULE" | jq .currentVersion)

curl -s -X PATCH "$FRAUD/rules/$RULE" -H 'Content-Type: application/json' \
  -d "{\"expectedVersion\": $VERSION, \"changeReason\": \"Try a lower threshold\", \"configuration\": {\"minimumAmount\": 4000}}" | jq
curl -s "$FRAUD/rules/$RULE" | jq '.versions[] | {version, configuration, changeReason}'
```

Restore the default afterwards:

```bash
curl -s -X PATCH "$FRAUD/rules/$RULE" -H 'Content-Type: application/json' \
  -d "{\"expectedVersion\": $((VERSION + 1)), \"changeReason\": \"Restore the default\", \"configuration\": {\"minimumAmount\": 5000}}" | jq .configuration
```

| Field             | Rules                                                                          |
| ----------------- | ------------------------------------------------------------------------------ |
| `expectedVersion` | Required. If someone changed the rule in the meantime, the request is refused  |
| `changeReason`    | Required, at most 255 characters                                               |
| `enabled`         | Optional                                                                       |
| `riskPoints`      | Optional, 0 to 100                                                             |
| `configuration`   | Optional. Must contain all thresholds of the rule and nothing else             |

At least one of the last three is needed. What is left out stays as it is.

## Assessing a payment

The payment service sends this request before it calls the ledger:

```json
{
  "paymentId": "a4163029-84d7-40d9-87d8-2ff1bc58f4e0",
  "sourceAccountId": "29c2b9ad-f251-457c-8912-faa5583060cd",
  "destinationAccountId": "63064dd2-07e5-4cdf-99d8-3dfbcc1c5740",
  "amount": 6000.00,
  "currency": "USD"
}
```

```json
{
  "assessmentId": "0b0a6a0e-44a7-4b5e-8a43-6a7d0d0f8f7a",
  "paymentId": "a4163029-84d7-40d9-87d8-2ff1bc58f4e0",
  "riskScore": 50,
  "riskLevel": "MEDIUM",
  "decision": "REVIEW",
  "triggeredRules": [{ "ruleCode": "HIGH_TRANSACTION_AMOUNT", "riskPoints": 50, "ruleVersion": 1 }],
  "assessedAt": "2026-12-30T01:34:10.521340Z"
}
```

The answer is `200` for a new and for a repeated request. The path is internal, and the gateway
must never expose it.

## Errors

Errors use the same `application/problem+json` format as the
[account service](account-service.md#errors). Use `code` in client logic.

| Status | Code                         | Meaning                                                       |
| ------ | ---------------------------- | ------------------------------------------------------------- |
| 400    | `INVALID_FRAUD_REQUEST`      | A field, parameter or the JSON is invalid                     |
| 400    | `INVALID_AMOUNT`             | The amount is not positive or has too many digits             |
| 400    | `UNSUPPORTED_CURRENCY`       | The currency is not `USD`                                     |
| 400    | `INVALID_RULE_CONFIGURATION` | The thresholds do not fit the rule                            |
| 404    | `ASSESSMENT_NOT_FOUND`       | The assessment does not exist, or the payment has none        |
| 404    | `ALERT_NOT_FOUND`            | The alert does not exist                                      |
| 404    | `RULE_NOT_FOUND`             | The rule does not exist                                       |
| 409    | `ASSESSMENT_CONFLICT`        | The payment was assessed with other details                   |
| 409    | `RULE_VERSION_CONFLICT`      | The rule has changed since `expectedVersion`                  |
| 500    | `INTERNAL_ERROR`             | An unexpected error occurred                                  |
| 503    | `FRAUD_SERVICE_BUSY`         | Too many requests for one account or rule at once. Try again  |

Every response has an `X-Correlation-Id` header, which also appears in the logs.
