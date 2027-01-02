# Payment service API

The payment service takes payment requests, has the ledger move the money and keeps
track of the outcome. It never calculates balances.

- **Base URL:** `http://localhost:8082`
- **Swagger UI:** <http://localhost:8082/swagger-ui.html>
- **OpenAPI:** <http://localhost:8082/v3/api-docs>

| Method | Path                              | Purpose                              |
| ------ | --------------------------------- | ------------------------------------ |
| `POST` | `/api/v1/payments`                | Pay from one account to another      |
| `GET`  | `/api/v1/payments`                | Search payments                      |
| `GET`  | `/api/v1/payments/{id}`           | Get a payment                        |
| `GET`  | `/api/v1/payments/{id}/history`   | List a payment's status changes      |
| `GET`  | `/api/v1/payments/summary`        | Calculate statistics                 |
| `GET`  | `/api/v1/payments/timeline`       | Divide statistics into days or hours |
| `POST` | `/api/v1/payments/{id}/refund`    | Refund a payment in full             |
| `GET`  | `/api/v1/payments/{id}/refunds`   | List a payment's refunds             |
| `GET`  | `/api/v1/refunds/{id}`            | Get a refund                         |

Each request needs the [secret of a service that may use the endpoint](../adr/027-authenticated-service-calls.md). In local
development, requests from the same computer are accepted without one (`LOCAL_DEVELOPMENT_ACCESS=true`).

Two more groups are not for clients. [Operator review](operator-review.md) decides about held and
unclear payments. `/internal/v1/payments/verification` returns payments page by page for the
[reconciliation service](../architecture/financial-reconciliation.md) and cannot change anything. For the
[Simulation Lab](../adr/033-simulation-lab.md), `/internal/v1/payments/verification/{id}/events` also tells when the
events of a payment were published, and `/internal/v1/demo-allowance` counts its payments against the visitor's limit.

## Try it

Start the account, ledger, payment and fraud services as described in the
[README](../../README.md#getting-started). The examples use
[jq](https://jqlang.org) and `uuidgen`. Run them in order in one shell.

### Prepare two accounts

```bash
ACCOUNTS=http://localhost:8081/api/v1
PAYMENTS=http://localhost:8082/api/v1
LEDGER=http://localhost:8083

open_account() {
  customer=$(curl -s -X POST "$ACCOUNTS/customers" -H 'Content-Type: application/json' \
    -d "{\"firstName\": \"$1\", \"lastName\": \"Example\", \"email\": \"$(uuidgen)@example.com\"}" | jq -r .id)
  account=$(curl -s -X POST "$ACCOUNTS/accounts" -H 'Content-Type: application/json' \
    -d "{\"customerId\": \"$customer\", \"accountType\": \"CHECKING\", \"currency\": \"USD\"}" | jq -r .id)
  curl -s -o /dev/null -X POST "$LEDGER/internal/v1/ledger/accounts" -H 'Content-Type: application/json' \
    -d "{\"accountId\": \"$account\"}"
  echo "$account"
}

ALICE=$(open_account Alice)
BOB=$(open_account Bob)

curl -s -o /dev/null -X POST "$LEDGER/internal/v1/ledger/deposits" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $(uuidgen)" \
  -d "{\"accountId\": \"$ALICE\", \"amount\": 1000.00, \"currency\": \"USD\", \"referenceId\": \"$(uuidgen)\"}"
```

### Pay

```bash
KEY=$(uuidgen)
REQUEST="{\"sourceAccountId\": \"$ALICE\", \"destinationAccountId\": \"$BOB\", \"amount\": 200.00, \"currency\": \"USD\", \"description\": \"Payment for services\"}"

PAYMENT_ID=$(curl -s -X POST "$PAYMENTS/payments" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $KEY" -d "$REQUEST" | jq -r .id)
curl -s "$PAYMENTS/payments/$PAYMENT_ID" | jq
```

Both requests return the payment:

```json
{
  "id": "a4163029-84d7-40d9-87d8-2ff1bc58f4e0",
  "paymentReference": "PAY-89SSPQTHPF1A",
  "sourceAccountId": "29c2b9ad-f251-457c-8912-faa5583060cd",
  "destinationAccountId": "63064dd2-07e5-4cdf-99d8-3dfbcc1c5740",
  "amount": 200.00,
  "currency": "USD",
  "description": "Payment for services",
  "status": "COMPLETED",
  "failureCode": null,
  "failureReason": null,
  "createdAt": "2026-12-30T01:34:10.039986Z",
  "updatedAt": "2026-12-30T01:34:11.009860Z",
  "completedAt": "2026-12-30T01:34:11.009860Z"
}
```

### Repeat the payment

```bash
curl -s -i -X POST "$PAYMENTS/payments" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $KEY" -d "$REQUEST"
```

Returns `200 OK` with the same payment and `Idempotent-Replayed: true`. No money
moves.

### Pay more than the account holds

```bash
curl -s -X POST "$PAYMENTS/payments" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $(uuidgen)" \
  -d "{\"sourceAccountId\": \"$ALICE\", \"destinationAccountId\": \"$BOB\", \"amount\": 2000.00, \"currency\": \"USD\"}" | jq
```

Returns `422` with the code `INSUFFICIENT_FUNDS`. The rejected payment is stored, and
the response includes it as `payment`.

### Pay an amount that the fraud screening declines

```bash
curl -s -X POST "$PAYMENTS/payments" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $(uuidgen)" \
  -d "{\"sourceAccountId\": \"$ALICE\", \"destinationAccountId\": \"$BOB\", \"amount\": 12000.00, \"currency\": \"USD\"}" | jq
```

Returns `422` with the code `PAYMENT_DECLINED` and the stored payment. The answer does not say
which rule was the reason. With an amount of 6,000, the payment is stored as `FRAUD_REVIEW` and
the answer is `202`. The [fraud guide](fraud-service.md#try-it) shows the other side.

### Refund the payment

```bash
curl -s -X POST "$PAYMENTS/payments/$PAYMENT_ID/refund" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $(uuidgen)" -d '{"reason": "Customer requested refund"}' | jq
curl -s "$PAYMENTS/payments/$PAYMENT_ID/refunds" | jq
```

A refund always covers the full amount, so a request with an `amount` is rejected.
Refunds work even if an account was frozen after the payment.

### Follow what happened

```bash
curl -s "$PAYMENTS/payments/$PAYMENT_ID/history" | jq
```

### Search

```bash
curl -s "$PAYMENTS/payments?accountId=$ALICE&status=REFUNDED&minAmount=100&sort=createdAt,desc&page=0&size=20" | jq
```

| Parameter                | Default          | Rules                                                       |
| ------------------------ | ---------------- | ----------------------------------------------------------- |
| `status`                 | None             | A payment status. Repeat it to include several              |
| `accountId`              | None             | Payments from or to this account. Repeat it for up to 50 accounts |
| `reference`              | None             | Exact payment reference                                     |
| `from`, `to`             | None             | Creation time in ISO 8601; `from` is included and `to` is not |
| `minAmount`, `maxAmount` | None             | Both limits are included                                    |
| `page`                   | `0`              | 0 to 1,000,000                                              |
| `size`                   | `20`             | 1 to 100                                                    |
| `sort`                   | `createdAt,desc` | `createdAt` or `amount`, optionally with `,asc` or `,desc`  |

Filters are combined. Payments with equal sort values are ordered by ID.

### Statistics

```bash
curl -s "$PAYMENTS/payments/summary?from=2026-01-01T00:00:00Z" | jq
```

`from` and `to` are optional and refer to when a payment was created.

| Field                  | Meaning                                                                 |
| ---------------------- | ----------------------------------------------------------------------- |
| `totalPayments`        | All payments                                                            |
| `completedPayments`    | Transferred and not refunded, including those with a refund in progress |
| `refundedPayments`     | Transferred and refunded                                                |
| `rejectedPayments`     | Refused by a business rule                                              |
| `failedPayments`       | Ended by a technical problem, with no money moved                       |
| `pendingPayments`      | Not finished yet                                                        |
| `manualReviewPayments` | Outcome could not be established automatically                          |
| `fraudReviewPayments`  | Held by the fraud screening, with no money moved                        |
| `totalProcessedAmount` | All confirmed transfers, including those refunded later                 |
| `totalRefundedAmount`  | All confirmed refunds                                                   |
| `netProcessedAmount`   | Processed minus refunded                                                |
| `successRate`          | Percentage of finished payments whose transfer was confirmed            |

Each payment is in exactly one count, so the counts add up to the total. A refunded
payment still counts as a success, because the payment itself worked. `successRate`
ignores payments whose transfer has no confirmed outcome yet, and it is `null` if no
payment has finished.

### Statistics over time

```bash
curl -s "$PAYMENTS/payments/timeline?from=2026-12-29T06:00:00Z&to=2026-12-31T06:00:00Z&timeZone=America/Chicago" | jq
```

```json
[
  {
    "start": "2026-12-29T06:00:00Z",
    "totalPayments": 3,
    "reviewPayments": 1,
    "processedAmount": 130.10,
    "refundedAmount": 30.00,
    "netAmount": 100.10
  },
  {
    "start": "2026-12-30T06:00:00Z",
    "totalPayments": 0,
    "reviewPayments": 0,
    "processedAmount": 0.00,
    "refundedAmount": 0.00,
    "netAmount": 0.00
  }
]
```

| Parameter    | Default | Rules                                                            |
| ------------ | ------- | ---------------------------------------------------------------- |
| `from`, `to` | None    | Both are required, with at most 750 intervals between them       |
| `interval`   | `DAY`   | `DAY` or `HOUR`                                                  |
| `timeZone`   | `UTC`   | Decides when a day begins, for example `America/Chicago`         |

- A payment belongs to the interval in which it was **created**, with its **current** state. A refund
  therefore changes the day of the payment and not the day of the refund.
- The definitions are those of the summary, so the intervals add up to the summary of the same period.
  `reviewPayments` contains `FRAUD_REVIEW` and `MANUAL_REVIEW`.
- Intervals without payments are included. Days follow daylight saving time.

## Responses to payments and refunds

| Status        | Meaning                                                                    |
| ------------- | -------------------------------------------------------------------------- |
| `201`         | Finished successfully                                                      |
| `200`         | An earlier request with this key finished successfully                     |
| `202`         | Stored but not finished. This includes `MANUAL_REVIEW` and `FRAUD_REVIEW`  |
| `404`, `422`  | Rejected by a business rule. The response includes the payment or refund   |
| `502`, `503`  | Failed for a technical reason, and it is certain that no money moved       |

- `Location` points to the payment or refund for all of these.
- After a `202`, follow the `Location` or repeat the request with the same key. **Do
  not** pay again with a new key: the first payment may still succeed.
- A rejected or failed payment never changes. To try again, use a new key.

## Request rules

| Field             | Rules                                                                        |
| ----------------- | ---------------------------------------------------------------------------- |
| `Idempotency-Key` | Required header for payments and refunds. 1 to 255 visible ASCII characters  |
| `X-Correlation-Id` | Optional header, at most 64 letters, digits, `.`, `_` or `-`. Generated if missing or invalid |
| `amount`          | Greater than zero, at most two decimal places and 17 digits before them      |
| `currency`        | `USD` only                                                                   |
| `description`     | Optional, at most 255 characters, no control characters                      |
| `reason`          | Required for refunds, with the same limits                                   |

Unknown fields are rejected.

## Idempotency

| Request                               | Result                                                 |
| ------------------------------------- | ------------------------------------------------------ |
| Same key, same request                | The same payment or refund **in its current state**    |
| Same key, different request           | `409 IDEMPOTENCY_CONFLICT`                             |
| Same key, after an error without a stored `payment` or `refund` | Processed as a new request |

Keys are shared by payments and refunds and do not expire.
[ADR 008](../adr/008-payment-idempotency.md) has the details.

## Errors

Errors use the same `application/problem+json` format as the
[account service](account-service.md#errors). Use `code` in client logic.

| Status | Code                          | Meaning                                                |
| ------ | ----------------------------- | ------------------------------------------------------ |
| 400    | `INVALID_PAYMENT_REQUEST`     | A field, header, parameter or the JSON is invalid      |
| 400    | `INVALID_AMOUNT`              | The amount breaks the rules above                      |
| 400    | `UNSUPPORTED_CURRENCY`        | The currency is not `USD`                              |
| 400    | `SAME_ACCOUNT_TRANSFER`       | Source and destination are the same                    |
| 404    | `PAYMENT_NOT_FOUND`           | The payment does not exist                             |
| 404    | `REFUND_NOT_FOUND`            | The refund does not exist                              |
| 409    | `IDEMPOTENCY_CONFLICT`        | The key was used for a different request               |
| 409    | `INVALID_PAYMENT_STATE`       | The payment's outcome is not settled yet               |
| 409    | `REFUND_IN_PROGRESS`          | Another refund is being processed                      |
| 409    | `ALREADY_REFUNDED`            | The payment was refunded                               |
| 422    | `REFUND_NOT_ALLOWED`          | The payment was rejected or failed                     |
| 500    | `INTERNAL_ERROR`              | Unexpected error. Repeat the request with the same key |

These describe a stored payment or refund that was rejected or failed:

| Status | Code                          | Meaning                                                |
| ------ | ----------------------------- | ------------------------------------------------------ |
| 404    | `ACCOUNT_NOT_FOUND`           | The account service does not know the account          |
| 404    | `LEDGER_ACCOUNT_NOT_FOUND`    | The account has no ledger wallet                       |
| 422    | `PAYMENT_DECLINED`            | The fraud screening declined the payment               |
| 422    | `REVIEW_REJECTED`             | An operator declined the held payment                  |
| 422    | `ACCOUNT_FROZEN`              | An account is not active                               |
| 422    | `CURRENCY_MISMATCH`           | An account uses another currency                       |
| 422    | `INSUFFICIENT_FUNDS`          | The payer, or for a refund the recipient, has too little money |
| 422    | `BALANCE_LIMIT_EXCEEDED`      | The new balance would be too large to store            |
| 502    | `LEDGER_REQUEST_INVALID`      | The ledger did not accept the request                  |
| 503    | `ACCOUNT_SERVICE_UNAVAILABLE` | The accounts could not be checked in time              |
| 503    | `LEDGER_SERVICE_UNAVAILABLE`, `LEDGER_BUSY` | The ledger could not process it in time  |

A payment in `MANUAL_REVIEW` has the `failureCode` `LEDGER_OUTCOME_UNKNOWN`,
`LEDGER_MISMATCH` or the ledger's own conflict code. An operator can
[have the ledger asked again](operator-review.md#actions).

A payment in `FRAUD_REVIEW` was never sent to the ledger and cannot be refunded. It has one of
these codes as `failureCode`:

| Code                          | Meaning                                                              |
| ----------------------------- | -------------------------------------------------------------------- |
| `FRAUD_REVIEW_REQUIRED`       | The fraud service wants a person to look at it                       |
| `FRAUD_SCREENING_UNAVAILABLE` | The fraud service did not answer in time, after several attempts     |
| `FRAUD_SCREENING_FAILED`      | The fraud service refused to assess it                               |

An operator can [approve or reject it](operator-review.md). A payment that was rejected in a review has
the status `REJECTED` and the code `REVIEW_REJECTED`.

## Events and notifications

The service also publishes [payment events](../architecture/kafka-event-contracts.md#payment-events).
The [notification service](notification-service.md) turns them into messages for both
customers.
