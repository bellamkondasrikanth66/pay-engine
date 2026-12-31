# Frontend integration

Everything that a web page needs to use PayEngine through the [API gateway](api-gateway.md). This is the
contract that the [frontend](../frontend/api-integration.md) of this repository relies on.

- **Base URL:** the address of the page itself. A web server, or Vite in development, passes `/api` to the gateway
- **Approved origin:** `http://localhost:5173`, set with `GATEWAY_ALLOWED_ORIGINS`
- **Routes:** the [approved endpoints](api-gateway.md#approved-endpoints) and nothing else
- **Access:** a [demo session](demo-sessions.md), or the development workspace on the same computer

There is no login. A session separates visitors, but it does not say who somebody is. Never build a page that suggests
that an account belongs to a person.

## Requests

| Header             | When                                                                             |
| ------------------ | -------------------------------------------------------------------------------- |
| `Content-Type`     | `application/json`, for every `POST`. `PATCH` has no body                        |
| `Idempotency-Key`  | For payments and refunds. A new UUID for each decision of the user               |
| `X-Correlation-Id` | Optional. The gateway creates one and returns it. Show it with error messages    |
| `X-CSRF-Token`     | With every `POST`, `PATCH` and `DELETE` of a visitor, from [the session](demo-sessions.md#headers) |
| `X-Workspace-Generation` | With every request of a visitor, from the session                          |

The browser adds the cookie of the session by itself, because the page and the API have the same origin. Leave out
`credentials: 'include'`, and never try to read or store the cookie.

A page can read `Location`, `Retry-After`, `Idempotent-Replayed`, `X-Correlation-Id` and the
`X-RateLimit-*` headers. Resolve `Location` against the base URL, because it contains only a path.

Amounts are JSON numbers with two decimal places. Do not calculate with them in JavaScript. Send an
amount as a string, such as `"200.00"`, to keep it exact.

## Accounts

Creating a customer and an account works through the gateway. The account gets an **empty** wallet
[about a second later](../adr/025-automatic-wallets.md). Until then, its balance is `404` and a payment is rejected with
`LEDGER_ACCOUNT_NOT_FOUND`, so ask for the balance until it is there. Then the account can receive payments.
Simulated deposits can only be made [on the local computer](payment-service.md#prepare-two-accounts), or together with
[demo data](../frontend/demo-data.md).

To follow the examples, run that preparation first. It sets `ALICE` and `BOB` in the development workspace. The
examples use that workspace too, which needs [a header](demo-sessions.md#development-access) in every request:

```bash
GATEWAY=http://localhost:8080/api/v1
gw() { curl -s -H 'X-Development-Access: true' "$@"; }

gw "$GATEWAY/accounts/$ALICE" | jq
gw "$GATEWAY/ledger/accounts/$ALICE/balance" | jq
```

```json
{
  "accountId": "409cc236-bd75-433f-aa0c-d86022be8e5e",
  "balance": 1000.00,
  "currency": "USD",
  "updatedAt": "2026-12-31T01:59:41.799888Z"
}
```

Accounts contain `customerName`. Payments and ledger entries contain only account IDs, so ask for the names
and balances of a whole table at once, with up to 50 IDs in each request:

```bash
gw "$GATEWAY/accounts?id=$ALICE&id=$BOB&size=50" | jq '.content[] | {id, customerName, accountNumber}'
gw "$GATEWAY/ledger/balances?accountId=$ALICE&accountId=$BOB" | jq
```

An account without a wallet is missing in the second answer. `GET /api/v1/accounts?search=ali` finds
accounts by a part of the name or by the beginning of the account number.

## Pay

```bash
KEY=$(uuidgen)
REQUEST="{\"sourceAccountId\": \"$ALICE\", \"destinationAccountId\": \"$BOB\", \"amount\": \"200.00\", \"currency\": \"USD\", \"description\": \"Payment for services\"}"

PAYMENT_ID=$(gw -X POST "$GATEWAY/payments" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $KEY" -d "$REQUEST" | jq -r .id)
gw "$GATEWAY/payments/$PAYMENT_ID" | jq
gw "$GATEWAY/payments/$PAYMENT_ID/history" | jq
```

The payment:

```json
{
  "id": "65ebe4c1-fe43-459c-b798-d8b8d354f96d",
  "paymentReference": "PAY-6TBFNW49XBDX",
  "sourceAccountId": "409cc236-bd75-433f-aa0c-d86022be8e5e",
  "destinationAccountId": "55c9e9cb-e653-4bb7-8fee-cb9471e57add",
  "amount": 200.00,
  "currency": "USD",
  "description": "Payment for services",
  "status": "COMPLETED",
  "failureCode": null,
  "failureReason": null,
  "createdAt": "2026-12-31T01:59:41.357814Z",
  "updatedAt": "2026-12-31T01:59:41.483329Z",
  "completedAt": "2026-12-31T01:59:41.483329Z"
}
```

What to do with each answer:

| Answer                          | Meaning                             | What the page does                                    |
| ------------------------------- | ----------------------------------- | ----------------------------------------------------- |
| `201`, or `200` for a repetition | Finished                           | Show the payment                                      |
| `202`                           | Stored, but not finished            | [Follow it](#follow-an-unfinished-payment)            |
| `400`                           | The input is wrong. Nothing is stored | Show the [errors](#validation-errors)               |
| `401 SESSION_REQUIRED`          | The demo has ended. Nothing was submitted | Show the welcome page                           |
| `409 WORKSPACE_REPLACED`        | The demo was reset. Nothing was submitted | Forget the form and the key. Load the session again |
| `409 DEMO_LIMIT_REACHED`        | The visitor has used up a [limit](../adr/032-demo-limits.md) | Show `detail`                |
| `409 IDEMPOTENCY_CONFLICT`      | The key belongs to another payment  | A defect of the page. Do not repeat it                |
| `404`, `422`, `502` or `503` with `payment` | Rejected or failed for good. No money moved | Show `detail`. A new attempt needs a new key |
| `429`                           | Too many requests                   | Wait for [`Retry-After`](#rate-limits), then use the same key |
| `outcome` is `NOT_PERFORMED`    | The payment was never submitted     | Offer to try again with the same key                  |
| `outcome` is `UNKNOWN`          | **The money may have moved**        | Repeat it with the same key until there is an answer  |
| No answer at all                | The same as `UNKNOWN`               | The same                                              |

### Idempotency keys

The key makes it safe to repeat a payment. It works only if the page follows these rules:

1. Create the key when the user confirms the payment, not when the request is sent.
2. Store it with the content of the form, for example in `sessionStorage`, before the first request.
3. Use the same key for every repetition of this payment, also after a reload.
4. Create a new key only for a new decision of the user, or after a final rejection.

A repeated request returns the payment **in its current state**, with `Idempotent-Replayed: true`.

```js
async function pay(payment, key, session) {
  for (let attempt = 0; attempt < 5; attempt++) {
    const response = await fetch('/api/v1/payments', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'Idempotency-Key': key,
        'X-CSRF-Token': session.csrfToken,
        'X-Workspace-Generation': session.generation,
      },
      body: JSON.stringify(payment),
    }).catch(() => null); // no answer: the outcome is unknown

    const body = await response?.json();
    const repeat = !response || response.status === 429 || (response.status >= 500 && body.outcome);
    if (!repeat) return { status: response.status, body };

    const seconds = Number(response?.headers.get('Retry-After')) || 2 ** attempt;
    await new Promise((resolve) => setTimeout(resolve, seconds * 1000));
  }
  throw new Error('Still no answer. Keep the key and let the user try again.');
}
```

### Follow an unfinished payment

| Status                                                            | Meaning                                       | Final |
| ----------------------------------------------------------------- | --------------------------------------------- | ----- |
| `INITIATED`, `VALIDATING`, `PROCESSING`                            | In progress                                   | No    |
| `RETRY_SCHEDULED`                                                  | A service was unavailable. No money has moved yet | No |
| `PENDING_CONFIRMATION`                                             | The money may have moved. It is being checked | No    |
| `FRAUD_REVIEW`                                                     | Held for a review. No money has moved         | No, but only an operator can continue |
| `MANUAL_REVIEW`                                                    | The outcome needs a person to look at it      | No, but only an operator can continue |
| `COMPLETED`                                                        | Paid                                          | Yes, until a refund |
| `REJECTED`, `FAILED`                                               | Not paid                                      | Yes   |
| `REFUND_PENDING`                                                   | A refund is in progress                       | No    |
| `REFUNDED`                                                         | Paid and refunded                             | Yes   |

Ask for the status with `GET /api/v1/payments/{id}`, which never changes anything:

- Wait 1 second, then 2, 4 and 8, and then 15 seconds between requests.
- Stop at a final status. For `FRAUD_REVIEW` and `MANUAL_REVIEW`, ask once a minute or only when the
  user opens the page, because a person has to decide.
- After `429`, wait for `Retry-After`.
- Never treat a long wait as a failure, and never pay again because of it.

### Payments under review

A held payment is answered with `202`:

```bash
gw -X POST "$GATEWAY/payments" -H 'Content-Type: application/json' -H "Idempotency-Key: $(uuidgen)" \
  -d "{\"sourceAccountId\": \"$ALICE\", \"destinationAccountId\": \"$BOB\", \"amount\": \"6000.00\", \"currency\": \"USD\"}" \
  | jq '{status, failureCode, failureReason}'
```

```json
{
  "status": "FRAUD_REVIEW",
  "failureCode": "FRAUD_REVIEW_REQUIRED",
  "failureReason": "The payment is held for review. No money was moved."
}
```

Tell the customer exactly this. The rules behind it are not meant for them. Approving or rejecting is
only possible with the [local operator tools](operator-review.md).

## Refund

A refund always covers the full amount. It needs a key of its own, and the rules above apply:

```bash
gw -X POST "$GATEWAY/payments/$PAYMENT_ID/refund" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $(uuidgen)" -d '{"reason": "Wrong item"}' | jq
gw "$GATEWAY/payments/$PAYMENT_ID/refunds" | jq
```

The answer has the same status codes as a payment, and `Location` names the refund. If it is not
finished, follow it with `GET /api/v1/refunds/{id}`. `409 ALREADY_REFUNDED` and
`409 REFUND_IN_PROGRESS` mean that somebody was faster.

## Lists and pages

```bash
gw "$GATEWAY/payments?accountId=$ALICE&sort=createdAt,desc&page=0&size=20" | jq
gw "$GATEWAY/ledger/accounts/$ALICE/entries?page=0&size=20" | jq
```

Lists of accounts, payments, ledger entries, alerts and notifications have the same form:

```json
{
  "content": [],
  "page": 0,
  "size": 20,
  "totalElements": 0,
  "totalPages": 0
}
```

`page` starts at 0, and `size` is at most 100. The history and the refunds of a payment are plain
arrays. There is no list of customers. The filters of each list are in the guide of its service.

## Errors

Every error is `application/problem+json`. Decide with `code`, and show `detail` to the user:

```json
{
  "title": "Rate limit exceeded",
  "status": 429,
  "detail": "Too many requests of this kind. Try again in 6 seconds.",
  "instance": "/api/v1/payments/65ebe4c1-fe43-459c-b798-d8b8d354f96d/refund",
  "code": "RATE_LIMIT_EXCEEDED",
  "outcome": "NOT_PERFORMED",
  "timestamp": "2026-12-31T01:58:21.669073Z",
  "correlationId": "dc37d56e-a84c-4be5-8b48-1991fe91cfe4"
}
```

`correlationId` and `outcome` are only in errors of [the gateway](api-gateway.md#errors). The header
`X-Correlation-Id` is always there.

### Validation errors

`errors` names the fields. `Idempotency-Key` appears there too if it is missing:

```json
{
  "title": "Invalid request",
  "status": 400,
  "detail": "One or more fields are invalid.",
  "instance": "/api/v1/payments",
  "code": "INVALID_PAYMENT_REQUEST",
  "errors": [
    { "field": "amount", "message": "must not be null" }
  ],
  "timestamp": "2026-12-31T01:59:41.881010Z"
}
```

Some rules have a code of their own and no `errors`, such as `INVALID_AMOUNT` and
`SAME_ACCOUNT_TRANSFER`. The [payment guide](payment-service.md#errors) lists them.

### Rate limits

- Wait the number of **seconds** in `Retry-After` before the next request of this kind.
- Reads and payments have separate [quotas](api-gateway.md#rate-limits), so a dashboard that polls too
  often does not stop payments.
- Each demo workspace has its own quotas, which all tabs share. Without a session, all programs on the same computer
  share theirs.
- A dashboard should load its parts together about every 15 seconds and pause while its tab is hidden.

## Dashboard data

```bash
gw "$GATEWAY/payments/summary" | jq
gw "$GATEWAY/payments/timeline?from=2026-12-01T06:00:00Z&to=2026-12-31T06:00:00Z&timeZone=America/Chicago" | jq
gw "$GATEWAY/fraud/summary" | jq
gw "$GATEWAY/fraud/alerts?size=5" | jq
gw "$GATEWAY/reconciliation/summary" | jq
```

| Source           | Notes                                                                                  |
| ---------------- | -------------------------------------------------------------------------------------- |
| Payments         | The [counts](payment-service.md#statistics) add up to the total. `fraudReviewPayments` are held |
| Payments over time | The [intervals](payment-service.md#statistics-over-time) add up to the counts and amounts of the same period |
| Fraud            | For a demonstration dashboard only. Never show it to the customer who made the payment |
| Reconciliation   | See the next table. Runs, findings and cases need the local tools                      |

Show these reconciliation numbers separately, and never add them up:

| Field                       | Meaning                                                                    |
| --------------------------- | -------------------------------------------------------------------------- |
| `clean`                     | Only this says that everything agrees. Do not derive it from the counts    |
| `confirmedDiscrepancies`    | Proven differences                                                         |
| `inconclusiveRecords`       | Could not be verified. **This is neither an error nor a success**          |
| `pendingVerification`       | Still being checked                                                        |
| `acknowledgedExceptions`    | Explained by an operator, and still not clean                              |
| `acknowledgedTestArtifacts` | Proven to come from tests                                                  |
| `ledger.consistent`         | Whether all balances match the entries of the ledger                       |

## Notifications

```bash
sleep 3   # they arrive shortly after the payment
gw "$GATEWAY/notifications/accounts/$ALICE?read=false&size=5" | jq
NOTIFICATION_ID=$(gw "$GATEWAY/notifications/accounts/$ALICE?size=1" | jq -r '.content[0].id')
gw -X PATCH "$GATEWAY/notifications/$NOTIFICATION_ID/read" | jq '{status, readAt}'
gw "$GATEWAY/notifications/summary?accountId=$ALICE" | jq
```

Marking one twice is harmless. Notifications are information only. For the state of a payment, ask
the payment service.

## Not available to a page

Deposits, account freezes, reviews, recovery, fraud rules and investigations stay with
[local tools](api-gateway.md#restricted-endpoints). A page must not contain operator credentials. The
gateway would drop them, and the browser already refuses to send them.
