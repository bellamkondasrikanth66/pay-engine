# API gateway

The API gateway is the only address that a client needs. It forwards approved requests to the
services, limits how many a client can send and adds a correlation ID.

- **Base URL:** `http://localhost:8080`
- **Design:** [API gateway architecture](../architecture/api-gateway.md)
- **For web pages:** [Frontend integration](frontend-integration.md)

**Every request needs a workspace.** A page gets one with a [demo session](demo-sessions.md). The examples in these
guides use the development workspace instead. That works on the same computer only, with
`LOCAL_DEVELOPMENT_ACCESS=true` and the header `X-Development-Access: true`. Without either, the answer is
`401 SESSION_REQUIRED`.

## Approved endpoints

This list is complete. Everything else gets `404 ENDPOINT_NOT_AVAILABLE`, including every endpoint
that a service adds later.

| Method  | Path                                     | Service        | Rate limit                 |
| ------- | ---------------------------------------- | -------------- | -------------------------- |
| `POST`  | `/api/v1/customers`                      | Account        | `ACCOUNT_CREATION`         |
| `GET`   | `/api/v1/customers/{id}`                 | Account        | `GENERAL_READ`             |
| `POST`  | `/api/v1/accounts`                       | Account        | `ACCOUNT_CREATION`         |
| `GET`   | `/api/v1/accounts`                       | Account        | `GENERAL_READ`             |
| `GET`   | `/api/v1/accounts/{id}`                  | Account        | `GENERAL_READ`             |
| `GET`   | `/api/v1/simulations`                    | Account        | `SIMULATION_READ`          |
| `GET`   | `/api/v1/simulations/{scenario}`         | Account        | `SIMULATION_READ`          |
| `GET`   | `/api/v1/simulations/{scenario}/recording` | Account      | `SIMULATION_READ`          |
| `POST`  | `/api/v1/simulations/{scenario}/runs`    | Account        | `SIMULATION_START`         |
| `GET`   | `/api/v1/simulation-runs`                | Account        | `SIMULATION_READ`          |
| `GET`   | `/api/v1/simulation-runs/{id}`           | Account        | `SIMULATION_READ`          |
| `POST`  | `/api/v1/payments`                       | Payment        | `PAYMENT_CREATION`         |
| `GET`   | `/api/v1/payments`                       | Payment        | `GENERAL_READ`             |
| `GET`   | `/api/v1/payments/summary`               | Payment        | `GENERAL_READ`             |
| `GET`   | `/api/v1/payments/timeline`              | Payment        | `GENERAL_READ`             |
| `GET`   | `/api/v1/payments/{id}`                  | Payment        | `GENERAL_READ`             |
| `GET`   | `/api/v1/payments/{id}/history`          | Payment        | `GENERAL_READ`             |
| `POST`  | `/api/v1/payments/{id}/refund`           | Payment        | `REFUND_CREATION`          |
| `GET`   | `/api/v1/payments/{id}/refunds`          | Payment        | `GENERAL_READ`             |
| `GET`   | `/api/v1/refunds/{id}`                   | Payment        | `GENERAL_READ`             |
| `GET`   | `/api/v1/ledger/balances`                | Ledger         | `GENERAL_READ`             |
| `GET`   | `/api/v1/ledger/accounts/{id}/balance`   | Ledger         | `GENERAL_READ`             |
| `GET`   | `/api/v1/ledger/accounts/{id}/entries`   | Ledger         | `GENERAL_READ`             |
| `GET`   | `/api/v1/ledger/transactions/{id}`       | Ledger         | `GENERAL_READ`             |
| `GET`   | `/api/v1/fraud/summary`                  | Fraud          | `FRAUD_ANALYTICS`          |
| `GET`   | `/api/v1/fraud/alerts`                   | Fraud          | `FRAUD_ANALYTICS`          |
| `GET`   | `/api/v1/fraud/alerts/{id}`              | Fraud          | `FRAUD_ANALYTICS`          |
| `GET`   | `/api/v1/notifications`                  | Notification   | `NOTIFICATION_READ`        |
| `GET`   | `/api/v1/notifications/summary`          | Notification   | `NOTIFICATION_READ`        |
| `GET`   | `/api/v1/notifications/{id}`             | Notification   | `NOTIFICATION_READ`        |
| `GET`   | `/api/v1/notifications/accounts/{id}`    | Notification   | `NOTIFICATION_READ`        |
| `PATCH` | `/api/v1/notifications/{id}/read`        | Notification   | `NOTIFICATION_UPDATE`      |
| `GET`   | `/api/v1/reconciliation/summary`         | Reconciliation | `RECONCILIATION_ANALYTICS` |

`{id}` must be a UUID, and `{scenario}` the name of a [simulation](simulations.md) such as `duplicate-payment`. Query parameters reach the service unchanged. The guides of the
[account](account-service.md), [payment](payment-service.md), [ledger](ledger-service.md),
[fraud](fraud-service.md), [notification](notification-service.md) and
[reconciliation](reconciliation-service.md) services describe them.

## Restricted endpoints

These work only on the computer that runs the services, and never through the gateway:

| Function                                                    | Where instead                                          |
| ----------------------------------------------------------- | ------------------------------------------------------ |
| Wallets, deposits, transfers and reversals in the ledger     | [Ledger service](ledger-service.md), internal          |
| Approving, rejecting and rechecking payments and refunds     | [Operator review](operator-review.md), protected       |
| Reconciliation runs, findings, cases and test evidence       | [Reconciliation service](reconciliation-service.md), changes are protected |
| Fraud rules and full assessments                             | [Fraud service](fraud-service.md)                      |
| Freezing and reactivating accounts                           | [Account service](account-service.md)                  |
| Actuator, OpenAPI and Swagger UI of the services             | The service itself                                     |

Operator functions also refuse every request that came through the gateway, even with the right
password. See [operator protection](../architecture/manual-review.md#operator-protection).

## Try it

Start Redis, the gateway and the services as described in the
[README](../../README.md#getting-started). The examples use [jq](https://jqlang.org) and `uuidgen`.

```bash
GATEWAY=http://localhost:8080/api/v1
DEV='X-Development-Access: true'

curl -s -i -X POST "$GATEWAY/customers" -H "$DEV" -H 'Content-Type: application/json' \
  -H 'X-Correlation-Id: gateway-example' \
  -d "{\"firstName\": \"Alice\", \"lastName\": \"Example\", \"email\": \"$(uuidgen)@example.com\"}"
```

The answer comes from the account service, with headers from the gateway:

```text
HTTP/1.1 201 Created
X-Correlation-Id: gateway-example
Cache-Control: no-store
X-RateLimit-Limit: 5
X-RateLimit-Remaining: 4
X-RateLimit-Reset: 3
Location: /api/v1/customers/6f91d717-bc49-4e53-883b-ea1d850a6179
```

An endpoint that is not approved:

```bash
curl -s -H "$DEV" "$GATEWAY/fraud/rules" | jq
```

```json
{
  "detail": "This endpoint does not exist or is not available through the gateway.",
  "instance": "/api/v1/fraud/rules",
  "status": 404,
  "title": "Endpoint not available",
  "code": "ENDPOINT_NOT_AVAILABLE",
  "timestamp": "2026-12-31T01:57:52.866132Z",
  "correlationId": "029b8f02-5c64-4560-81a7-75d5709f0d44"
}
```

The [frontend guide](frontend-integration.md#pay) continues with a payment.

## Rate limits

Each visitor has a separate quota for each category. Without a session, and for new sessions, the address counts:

| Category                   | Per minute | At once | Used for                               |
| -------------------------- | ---------- | ------- | -------------------------------------- |
| `GENERAL_READ`             | 120        | 30      | Customers, accounts, payments, ledger  |
| `ACCOUNT_CREATION`         | 20         | 5       | New customers and accounts             |
| `PAYMENT_CREATION`         | 30         | 10      | New payments                           |
| `REFUND_CREATION`          | 10         | 3       | New refunds                            |
| `FRAUD_ANALYTICS`          | 60         | 15      | Fraud statistics and alerts            |
| `RECONCILIATION_ANALYTICS` | 30         | 10      | Reconciliation summary                 |
| `NOTIFICATION_READ`        | 120        | 30      | Notifications                          |
| `NOTIFICATION_UPDATE`      | 60         | 20      | Marking notifications as read          |
| `SIMULATION_START`         | 10         | 3       | New simulation runs                    |
| `SIMULATION_READ`          | 120        | 30      | Simulations and their runs             |
| `DEMO_SESSION`             | 180        | 60      | Requests about the session itself      |
| `DEMO_LAUNCH`              | 5 per hour | 5       | New demo workspaces                    |
| `DEMO_RESET`               | 3 per hour | 3       | Resets of a demo                       |

"At once" is how many unused requests a client can save up. Every forwarded request counts, also
one that a service rejects and a repeated one with the same idempotency key.

| Header                  | Meaning                                                            |
| ----------------------- | ------------------------------------------------------------------ |
| `X-RateLimit-Limit`     | The most requests that are possible at once                        |
| `X-RateLimit-Remaining` | Requests that are possible right now                               |
| `X-RateLimit-Reset`     | **Seconds** until the quota is full again, not a point in time     |
| `Retry-After`           | **Seconds** until the next request is possible. Only if one was refused |

[Distributed rate limiting](../architecture/distributed-rate-limiting.md) explains the algorithm
and how to change the quotas.

## Errors

Errors of a service arrive unchanged. These come from the gateway itself, in the same
`application/problem+json` format and with a `correlationId`:

| Status | Code                       | Meaning                                                          |
| ------ | -------------------------- | ---------------------------------------------------------------- |
| 400    | `BAD_REQUEST`              | The request cannot be read                                       |
| 404    | `ENDPOINT_NOT_AVAILABLE`   | The endpoint is not approved, or an ID is not a UUID             |
| 405    | `METHOD_NOT_ALLOWED`       | The endpoint exists for the methods in `Allow` only              |
| 408    | `REQUEST_TIMEOUT`          | The client sent its request body too slowly                      |
| 413    | `CONTENT_TOO_LARGE`        | The body has more than 16 KB                                     |
| 415    | `UNSUPPORTED_MEDIA_TYPE`   | The body is not `application/json`                               |
| 429    | `RATE_LIMIT_EXCEEDED`      | The quota is used up. Wait for `Retry-After`                     |
| 500    | `INTERNAL_ERROR`           | Unexpected error                                                 |
| 502    | `BAD_GATEWAY`              | The connection broke before the service answered                 |
| 503    | `SERVICE_UNAVAILABLE`      | The service cannot be reached, or its circuit is open            |
| 503    | `RATE_LIMITER_UNAVAILABLE` | Redis cannot be reached, so no quota can be checked              |
| 504    | `GATEWAY_TIMEOUT`          | The service did not answer in time                               |

The errors about sessions, such as `401 SESSION_REQUIRED`, are in the [session guide](demo-sessions.md#errors).

A request from a web page that is not approved gets a plain `403` without a body.

For requests that change something, `outcome` tells what happened to them:

| `outcome`       | Meaning                                                                             |
| --------------- | ----------------------------------------------------------------------------------- |
| `NOT_PERFORMED` | The request never reached the service. Nothing has changed                          |
| `UNKNOWN`       | The service may have carried it out. Repeat it **with the same** `Idempotency-Key`   |

## Headers

| Direction         | Passed on                                                                          |
| ----------------- | ---------------------------------------------------------------------------------- |
| To the service    | `Accept`, `Content-Type`, `Idempotency-Key`, `X-Correlation-Id`                    |
| To the client     | `Content-Type`, `Location`, `Idempotent-Replayed`, `Retry-After`, `Allow`, `X-Correlation-Id` |

All others are dropped, among them `Authorization`, `Cookie`, `X-Forwarded-For`, `X-User-Id` and
`X-Operator`. `X-Correlation-Id` may have at most 64 letters, digits, `.`, `_` and `-`. Any other
value is replaced. `Location` contains only a path, which is valid at the gateway.

The gateway adds its own credentials and the workspace of the session. A client cannot choose either of them.

The gateway never creates an `Idempotency-Key`. Without one, the payment service answers
`400 INVALID_PAYMENT_REQUEST`.

## Health and metrics

`/actuator/health` tells whether the gateway runs, and `/actuator/health/readiness` whether it can
forward requests, which needs Redis. The state of the services does not count. These metrics are at
`/actuator/metrics/{name}`, counted since the gateway started. Only a developer on the same computer can read them, with
`LOCAL_DEVELOPMENT_ACCESS=true`:

| Name                                    | Tags                 | Counts                                      |
| --------------------------------------- | -------------------- | ------------------------------------------- |
| `payengine.gateway.requests`            | `category`, `status` | All requests, and how long they took        |
| `payengine.gateway.rate.limited`        | `category`           | Requests that were refused with `429`       |
| `payengine.gateway.redis.failures`      |                      | Requests refused because Redis did not answer |
| `payengine.gateway.downstream.failures` | `target`, `reason`   | Requests without an answer: `TIMEOUT`, `UNAVAILABLE`, `CONNECTION_LOST` or `CIRCUIT_OPEN` |
| `payengine.gateway.circuit.opened`      | `target`             | How often requests to a service were suspended |

No tag contains an ID, an address or a path.
