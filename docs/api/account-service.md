# Account service API

The account service manages customers, account metadata and account status. It
does not hold balances, which belong to the ledger service.

- **Base URL:** `http://localhost:8081`
- **Swagger UI:** <http://localhost:8081/swagger-ui.html>
- **OpenAPI:** <http://localhost:8081/v3/api-docs>

Each request needs the [secret of a service that may use the endpoint](../adr/027-authenticated-service-calls.md). In local
development, requests from the same computer are accepted without one (`LOCAL_DEVELOPMENT_ACCESS=true`). The
[README](../../README.md#getting-started) explains how to start the service.

| Method  | Path                           | Purpose                         |
| ------- | ------------------------------ | ------------------------------- |
| `POST`  | `/api/v1/customers`            | Create a customer               |
| `GET`   | `/api/v1/customers/{id}`       | Get a customer                  |
| `POST`  | `/api/v1/accounts`             | Open an account                 |
| `GET`   | `/api/v1/accounts/{id}`        | Get an account                  |
| `GET`   | `/api/v1/accounts`             | List accounts                   |
| `PATCH` | `/api/v1/accounts/{id}/status` | Freeze or reactivate an account |

The service also runs the [Simulation Lab](simulations.md) for visitors of the demo. Those endpoints have their own
guide, because they work only in a demo workspace.

The examples below use [jq](https://jqlang.org) to save IDs for later commands.
Run them in order in one shell.

## Customers

### Create a customer

```bash
CUSTOMER_ID=$(curl -s -X POST http://localhost:8081/api/v1/customers \
  -H 'Content-Type: application/json' \
  -d '{"firstName": "John", "lastName": "Smith", "email": "john.smith@example.com"}' \
  | jq -r .id)
echo "$CUSTOMER_ID"
```

Returns `201 Created` with the customer and a `Location` header:

```json
{
  "id": "d0c037b5-de55-4534-b107-6b0b9d1e194a",
  "firstName": "John",
  "lastName": "Smith",
  "email": "john.smith@example.com",
  "createdAt": "2026-12-30T00:24:09.785540Z",
  "updatedAt": "2026-12-30T00:24:09.785540Z"
}
```

| Field                   | Rules                                                               |
| ----------------------- | ------------------------------------------------------------------- |
| `firstName`, `lastName` | Required, at most 100 characters, no control characters             |
| `email`                 | Required, valid, at most 254 characters, ASCII only, and unique     |

Whitespace around values is removed. Emails are stored in lowercase, so addresses
that differ only by case are duplicates.

### Get a customer

```bash
curl -s "http://localhost:8081/api/v1/customers/$CUSTOMER_ID" | jq
```

## Accounts

### Open an account

```bash
ACCOUNT_ID=$(curl -s -X POST http://localhost:8081/api/v1/accounts \
  -H 'Content-Type: application/json' \
  -d "{\"customerId\": \"$CUSTOMER_ID\", \"accountType\": \"CHECKING\", \"currency\": \"USD\"}" \
  | jq -r .id)
echo "$ACCOUNT_ID"
```

Returns `201 Created` with the account and a `Location` header:

```json
{
  "id": "8d8e1841-ee24-4f2e-9f8d-d12189ffe3fa",
  "accountNumber": "PE300983251325",
  "customerId": "d0c037b5-de55-4534-b107-6b0b9d1e194a",
  "customerName": "John Smith",
  "accountType": "CHECKING",
  "currency": "USD",
  "status": "ACTIVE",
  "createdAt": "2026-12-30T00:24:10.121979Z",
  "updatedAt": "2026-12-30T00:24:10.121979Z"
}
```

| Field         | Rules                               |
| ------------- | ----------------------------------- |
| `customerId`  | Required, must be an existing customer |
| `accountType` | Required, `CHECKING` or `SAVINGS`   |
| `currency`    | Required, `USD` only                |

`customerName` is the current name of the customer. The service generates the account number. A customer can have several accounts,
including several of the same type.

The account can be used about a second later, when the ledger service has opened an empty wallet for it. If that service
is down, the account is created all the same, and the account service tries again after 2 seconds and then ever less
often, up to every 5 minutes. The answer says nothing about the wallet. To see whether it exists, ask the
[ledger for the balance](ledger-service.md), which is `404` until then.

| Variable                                    | Default                 | Meaning                                   |
| ------------------------------------------- | ----------------------- | ----------------------------------------- |
| `LEDGER_SERVICE_URL`                        | `http://localhost:8083` | Address of the ledger service             |
| `ACCOUNT_WALLET_PROVISIONING_ENABLED`       | `true`                  | Whether this instance opens wallets       |
| `ACCOUNT_WALLET_PROVISIONING_POLL_INTERVAL` | `1s`                    | Pause between two looks at the database   |
| `ACCOUNT_WALLET_PROVISIONING_INITIAL_DELAY` | `2s`                    | Delay after the first failure             |
| `ACCOUNT_WALLET_PROVISIONING_MAX_DELAY`     | `5m`                    | Longest delay between two attempts        |

### Get an account

```bash
curl -s "http://localhost:8081/api/v1/accounts/$ACCOUNT_ID" | jq
```

### List accounts

```bash
curl -s "http://localhost:8081/api/v1/accounts?customerId=$CUSTOMER_ID&status=ACTIVE&sort=createdAt,desc&page=0&size=20" | jq
```

| Parameter     | Default          | Rules                                                                                                                       |
| ------------- | ---------------- | --------------------------------------------------------------------------------------------------------------------------- |
| `id`          | None             | UUID. Repeat it for up to 50 accounts                                                                                       |
| `search`      | None             | Part of the customer's name or the beginning of the account number, at most 100 characters. Upper and lower case do not matter |
| `customerId`  | None             | UUID                                                                                                                        |
| `status`      | None             | `ACTIVE` or `FROZEN`                                                                                                        |
| `accountType` | None             | `CHECKING` or `SAVINGS`                                                                                                     |
| `page`        | `0`              | 0 to 1,000,000                                                                                                              |
| `size`        | `20`             | 1 to 100                                                                                                                    |
| `sort`        | `createdAt,desc` | `createdAt`, `updatedAt`, `accountNumber`, `accountType` or `status`, optionally followed by `,asc` (the default) or `,desc` |

Filters are combined. Values outside these rules are rejected, not adjusted.
Accounts with equal sort values are ordered by ID, so the order is always the
same.

The response contains `content`, `page`, `size`, `totalElements` and
`totalPages`.

### Freeze or reactivate an account

```bash
curl -s -X PATCH "http://localhost:8081/api/v1/accounts/$ACCOUNT_ID/status" \
  -H 'Content-Type: application/json' \
  -d '{"status": "FROZEN"}' | jq
```

```mermaid
stateDiagram-v2
    [*] --> ACTIVE: Account opened
    ACTIVE --> FROZEN: Freeze
    FROZEN --> ACTIVE: Reactivate
```

- New accounts are `ACTIVE`. Accounts cannot be closed yet.
- Requesting the current status succeeds and leaves the account unchanged,
  including `updatedAt`.
- If two updates overlap, the first to commit succeeds and the other receives
  `409 CONCURRENT_MODIFICATION`. Get the account again before retrying.
- The [ledger service](ledger-service.md) rejects new deposits and transfers for a
  frozen account.

## Errors

Every error uses the `application/problem+json` format from
[RFC 9457](https://www.rfc-editor.org/rfc/rfc9457):

```json
{
  "title": "Validation failed",
  "status": 400,
  "detail": "One or more fields are invalid.",
  "instance": "/api/v1/customers",
  "code": "VALIDATION_FAILED",
  "timestamp": "2026-12-30T00:24:10.255138Z",
  "errors": [
    { "field": "email", "message": "must be a well-formed email address" },
    { "field": "firstName", "message": "must not be blank" }
  ]
}
```

`instance` is the request path. `errors` is present only for
`VALIDATION_FAILED`. Use `code` in client logic, because the wording of `title`
and `detail` may change.

| Status | Code                      | Meaning                                              |
| ------ | ------------------------- | ---------------------------------------------------- |
| 400    | `VALIDATION_FAILED`       | A field, parameter or ID in the path is invalid      |
| 400    | `MALFORMED_REQUEST`       | The body is missing or is not valid JSON             |
| 404    | `CUSTOMER_NOT_FOUND`      | The customer does not exist                          |
| 404    | `ACCOUNT_NOT_FOUND`       | The account does not exist                           |
| 409    | `DUPLICATE_EMAIL`         | Another customer has this email address              |
| 409    | `CONCURRENT_MODIFICATION` | Another request changed the resource first           |
| 500    | `INTERNAL_ERROR`          | Unexpected error; details are only in the service log |

Other HTTP errors use the name of the status as the code, such as `NOT_FOUND` for
an unknown path or `METHOD_NOT_ALLOWED`.
