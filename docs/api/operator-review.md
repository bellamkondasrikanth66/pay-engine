# Operator review API

With this part of the payment service, an operator decides about held payments and settles
payments whose outcome is unknown. [Manual review](../architecture/manual-review.md) explains the
rules behind it.

- **Base URL:** `http://localhost:8082/internal/v1/reviews`
- **Swagger UI:** <http://localhost:8082/swagger-ui.html>, group *Internal: operator reviews*

| Method | Path                                                | Purpose                                         |
| ------ | --------------------------------------------------- | ----------------------------------------------- |
| `GET`  | `/internal/v1/reviews`                              | List what waits for an operator                 |
| `GET`  | `/internal/v1/reviews/{paymentId}`                  | Get a payment with every action and approval    |
| `POST` | `/internal/v1/reviews/{paymentId}/approve`          | Let a held payment continue                     |
| `POST` | `/internal/v1/reviews/{paymentId}/reject`           | Decline a held payment                          |
| `POST` | `/internal/v1/reviews/{paymentId}/retry-assessment` | Have a payment assessed that could not be before |
| `POST` | `/internal/v1/reviews/{paymentId}/recheck-ledger`   | Ask the ledger what became of a payment         |
| `POST` | `/internal/v1/reviews/refunds/{refundId}/recheck-ledger` | Ask the ledger what became of a refund     |

These endpoints are not for customers and must never be routed through the public gateway.

## Enable operator mode

Operator functions are **off by default**. `./scripts/init-env.sh` creates a random password in
`.env`. Enable them there:

```bash
sed -i.bak 's/^OPERATOR_MODE_ENABLED=.*/OPERATOR_MODE_ENABLED=true/' .env && rm .env.bak
```

Then restart the payment and reconciliation services. They accept operators only from the
computer they run on. This is
[protection for a local demonstration](../architecture/manual-review.md#operator-protection) and
no replacement for real authentication.

In Swagger UI, enter the name and password from `.env` under *Authorize*.

## Try it

Follow the [payment guide](payment-service.md#try-it) up to and including *Prepare two accounts*, and
continue in the same shell. Reading the credentials from `.env` keeps the password out of the
shell's history, and `curl` reads them from its standard input, so they are not in the process list
either:

```bash
set -a; source .env; set +a
REVIEWS=http://localhost:8082/internal/v1/reviews

operator() {
  printf 'user = "%s:%s"\n' "$OPERATOR_NAME" "$OPERATOR_PASSWORD" | curl -s -K - "$@"
}
decide() {
  operator -X POST "$REVIEWS/$1" -H 'Content-Type: application/json' \
    -d "{\"actionId\": \"$(uuidgen)\", \"reason\": \"$2\"}"
}
```

### Hold a payment

A payment of $6,000 is above the demonstration limit for a review:

```bash
curl -s -X POST "$LEDGER/internal/v1/ledger/deposits" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $(uuidgen)" \
  -d "{\"accountId\": \"$ALICE\", \"amount\": \"10000.00\", \"currency\": \"USD\", \"referenceId\": \"$(uuidgen)\"}" | jq -r .type

HELD=$(curl -s -X POST "$PAYMENTS/payments" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $(uuidgen)" \
  -d "{\"sourceAccountId\": \"$ALICE\", \"destinationAccountId\": \"$BOB\", \"amount\": \"6000.00\", \"currency\": \"USD\"}" \
  | jq -r .id)

operator "$REVIEWS/$HELD" | jq '.review | {status, category, allowedActions, amount, assessment}'
```

```json
{
  "status": "FRAUD_REVIEW",
  "category": "FRAUD_DECISION",
  "allowedActions": ["APPROVE", "REJECT"],
  "amount": 6000.00,
  "assessment": {
    "id": "55677afa-5d18-4ea6-870f-38201bfb0b62",
    "decision": "REVIEW",
    "riskScore": 50,
    "riskLevel": "MEDIUM",
    "triggeredRules": ["HIGH_TRANSACTION_AMOUNT"],
    "assessedAt": "2026-12-30T23:39:26.061694Z"
  }
}
```

### Approve it

```bash
decide "$HELD/approve" "Customer confirmed the payment by phone" \
  | jq '{outcome: .action.outcome, newStatus: .action.newStatus, status: .review.status}'
```

```json
{
  "outcome": "ACCEPTED",
  "newStatus": "VALIDATING",
  "status": "COMPLETED"
}
```

`action` describes the decision, which only lets the payment continue. `review.status` is where the
payment has got to since. It can also be `REJECTED`, for example because an account was frozen in the
meantime, or `RETRY_SCHEDULED` if a service is down.

A second decision comes too late:

```bash
decide "$HELD/reject" "Changed my mind" | jq '{status, code}'
```

```json
{
  "status": 409,
  "code": "REVIEW_NOT_PENDING"
}
```

Both are in the payment's audit:

```bash
operator "$REVIEWS/$HELD" | jq '.actions[] | {type, operator, reason, outcome, refusalCode}'
```

### Find what is waiting

```bash
operator "$REVIEWS?category=FRAUD_DECISION&sort=amount,desc&size=5" \
  | jq '.content[] | {paymentReference, amount, allowedActions}'
```

| Parameter    | Meaning                                                | Default         |
| ------------ | ------------------------------------------------------ | --------------- |
| `category`   | One of the categories below                            | All             |
| `reference`  | Exact payment reference                                | All             |
| `from`, `to` | Waiting since. `from` is included and `to` is not      | No limit        |
| `page`, `size` | Page from 0, and 1 to 100 entries                    | `0` and `20`    |
| `sort`       | `updatedAt`, `createdAt` or `amount`, with `,asc` or `,desc` | `updatedAt,asc` |

| Category                      | Meaning                                       | Allowed actions       |
| ----------------------------- | --------------------------------------------- | --------------------- |
| `FRAUD_DECISION`              | The fraud service wants a person to decide    | `APPROVE`, `REJECT`   |
| `FRAUD_SCREENING_UNAVAILABLE` | Held without an assessment                    | `RETRY_ASSESSMENT`, `REJECT` |
| `PAYMENT_OUTCOME`             | The transfer's outcome is unknown             | `RECHECK_LEDGER`      |
| `REFUND_OUTCOME`              | The reversal's outcome is unknown             | `RECHECK_LEDGER`      |

## Actions

| Field      | Rules                                                                            |
| ---------- | -------------------------------------------------------------------------------- |
| `actionId` | A new random UUID for every decision. Repeat it only to repeat the same request  |
| `reason`   | Required, at most 255 characters. Kept permanently and visible to operators only |

A repeated request returns the recorded action. There is no field for the operator's name,
because it comes from the credentials.

`recheck-ledger` answers `200` whatever it finds. `action.outcome` says what that was:
`CONFIRMED`, `MISMATCH`, `NOT_FOUND` or `UNAVAILABLE`. Only `CONFIRMED`
[changes the payment](../architecture/manual-review.md#unknown-outcomes).

## Errors

Errors use the same format as the [payment service](payment-service.md#errors).

| Status | Code                           | Meaning                                                       |
| ------ | ------------------------------ | ------------------------------------------------------------- |
| 400    | `INVALID_PAYMENT_REQUEST`      | The action ID or the reason is missing or invalid             |
| 401    | `OPERATOR_CREDENTIALS_REQUIRED` | No credentials, or wrong ones                                |
| 403    | `OPERATOR_MODE_DISABLED`       | Operator mode is off                                          |
| 403    | `OPERATOR_ACCESS_LOCAL_ONLY`   | The request came from another computer or through a proxy     |
| 404    | `PAYMENT_NOT_FOUND`, `REFUND_NOT_FOUND` | It does not exist                                    |
| 409    | `REVIEW_NOT_PENDING`           | It does not wait for this action, or no longer does           |
| 409    | `APPROVAL_NOT_ALLOWED`         | The fraud service blocked the payment                         |
| 409    | `ASSESSMENT_REQUIRED`          | The payment has to be assessed before it can be approved      |
| 409    | `ASSESSMENT_EXISTS`            | An existing assessment is final and is not repeated           |
| 409    | `OPERATOR_ACTION_CONFLICT`     | The action ID was used for a different request                |
