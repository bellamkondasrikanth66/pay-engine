# Ledger service API

The ledger service records simulated money movements and holds every balance.
[Double-entry accounting](../architecture/double-entry-accounting.md) explains the
model behind it.

- **Base URL:** `http://localhost:8083`
- **Swagger UI:** <http://localhost:8083/swagger-ui.html>
- **OpenAPI:** <http://localhost:8083/v3/api-docs>

| Method | Path                                             | Purpose                              |
| ------ | ------------------------------------------------ | ------------------------------------ |
| `POST` | `/internal/v1/ledger/accounts`                   | Create an account's ledger wallet    |
| `POST` | `/internal/v1/ledger/deposits`                   | Deposit simulated money              |
| `POST` | `/internal/v1/ledger/transfers`                  | Transfer between two accounts        |
| `POST` | `/internal/v1/ledger/transactions/{id}/reverse`  | Reverse a deposit or transfer        |
| `GET`  | `/internal/v1/ledger/postings/{referenceId}`     | Find a transaction by its reference  |
| `GET`  | `/internal/v1/ledger/verification/transactions`  | Read all transactions in pages, for reconciliation |
| `GET`  | `/internal/v1/ledger/verification/transactions/related` | Find a payment's transactions, for reconciliation |
| `GET`  | `/internal/v1/ledger/verification/integrity`     | Recalculate balances, journal and funding |
| `GET`  | `/api/v1/ledger/balances`                        | Get the balances of up to 50 accounts |
| `GET`  | `/api/v1/ledger/accounts/{id}/balance`           | Get an account's balance             |
| `GET`  | `/api/v1/ledger/accounts/{id}/entries`           | List an account's entries            |
| `GET`  | `/api/v1/ledger/transactions/{id}`               | Get a transaction with its entries   |

`/internal` endpoints are for other PayEngine services. They must never be routed
through the public gateway, which may expose only the `/api` reads. The service enforces this: it knows each
caller by [its own secret](../adr/027-authenticated-service-calls.md), and the gateway's secret does not open them. In
local development, requests from the same computer are accepted without one (`LOCAL_DEVELOPMENT_ACCESS=true`).

Account IDs in requests, balances and entry lists are always the IDs from the
[account service](account-service.md).

## Try it

Start both services as described in the
[README](../../README.md#getting-started). The examples use
[jq](https://jqlang.org) and `uuidgen`. Run them in order in one shell.

### Create two accounts

```bash
ACCOUNTS=http://localhost:8081/api/v1
LEDGER=http://localhost:8083

open_account() {
  customer=$(curl -s -X POST "$ACCOUNTS/customers" -H 'Content-Type: application/json' \
    -d "{\"firstName\": \"$1\", \"lastName\": \"Example\", \"email\": \"$(uuidgen)@example.com\"}" | jq -r .id)
  curl -s -X POST "$ACCOUNTS/accounts" -H 'Content-Type: application/json' \
    -d "{\"customerId\": \"$customer\", \"accountType\": \"CHECKING\", \"currency\": \"USD\"}" | jq -r .id
}

ALICE=$(open_account Alice)
BOB=$(open_account Bob)
```

### Create their ledger wallets

The account service [does this on its own](../adr/025-automatic-wallets.md) for every new account, about a second
later. This request does the same without waiting. It is needed for accounts from before December 31, 2026.

```bash
for account in "$ALICE" "$BOB"; do
  curl -s -X POST "$LEDGER/internal/v1/ledger/accounts" -H 'Content-Type: application/json' \
    -d "{\"accountId\": \"$account\"}" | jq
done
```

Returns `201 Created` for a new wallet, or `200 OK` if the account already has one.
The wallet starts at $0.00.

### Deposit simulated money

```bash
curl -s -X POST "$LEDGER/internal/v1/ledger/deposits" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $(uuidgen)" \
  -d "{\"accountId\": \"$ALICE\", \"amount\": 1000.00, \"currency\": \"USD\", \"referenceId\": \"$(uuidgen)\"}" | jq
```

### Transfer

```bash
KEY=$(uuidgen)
REFERENCE=$(uuidgen)
TRANSFER="{\"sourceAccountId\": \"$ALICE\", \"destinationAccountId\": \"$BOB\", \"amount\": 200.00, \"currency\": \"USD\", \"referenceId\": \"$REFERENCE\", \"description\": \"Simulated transfer\"}"

TRANSACTION=$(curl -s -X POST "$LEDGER/internal/v1/ledger/transfers" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $KEY" -d "$TRANSFER" | jq -r .id)
curl -s "$LEDGER/api/v1/ledger/transactions/$TRANSACTION" | jq
```

The transfer returns `201 Created` with the same body as the second request:

```json
{
  "id": "a801e223-c04a-472c-a850-10d0180d3e8e",
  "referenceId": "d65771bf-85b3-44ff-8cac-00f19219384c",
  "type": "TRANSFER",
  "amount": 200.00,
  "currency": "USD",
  "description": "Simulated transfer",
  "reversalOf": null,
  "createdAt": "2026-12-30T00:48:07.544914Z",
  "entries": [
    { "accountId": "9ed723fb-fbf9-4f7b-9b7a-a71fcc55eb8f", "accountCode": null, "entryType": "DEBIT", "amount": 200.00 },
    { "accountId": "6006758c-4609-4ca0-97cd-6bae408f231b", "accountCode": null, "entryType": "CREDIT", "amount": 200.00 }
  ]
}
```

In a deposit, the debit entry has no `accountId`. Its `accountCode` is
`SYSTEM_FUNDING_USD`.

### Repeat the transfer

```bash
curl -s -i -X POST "$LEDGER/internal/v1/ledger/transfers" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $KEY" -d "$TRANSFER"
```

The response has the same status and body, with the header
`Idempotent-Replayed: true`. No money moves.

### Find it by reference

```bash
curl -s "$LEDGER/internal/v1/ledger/postings/$REFERENCE" | jq
```

After a lost response, a `404` here means only that nothing has been committed
*yet*. The first request may still be running, so retry it with the same key instead
of treating the transfer as failed.

### Reverse the transfer

```bash
curl -s -X POST "$LEDGER/internal/v1/ledger/transactions/$TRANSACTION/reverse" \
  -H 'Content-Type: application/json' -H "Idempotency-Key: $(uuidgen)" \
  -d "{\"referenceId\": \"$(uuidgen)\", \"description\": \"Sent by mistake\"}" | jq
```

A reversal is always for the full amount. It posts a new transaction whose
`reversalOf` is the original's ID, and the original does not change. Each
transaction can be reversed once, and a reversal cannot itself be reversed. If the
recipient no longer has the money, the reversal is rejected.

### Read balances and entries

```bash
curl -s "$LEDGER/api/v1/ledger/accounts/$ALICE/balance" | jq
curl -s "$LEDGER/api/v1/ledger/accounts/$ALICE/entries?page=0&size=20" | jq
curl -s "$LEDGER/api/v1/ledger/balances?accountId=$ALICE&accountId=$BOB" | jq
```

Entries are listed newest first. For a customer account, a `CREDIT` adds money and
a `DEBIT` removes it. `page` is 0 to 1,000,000 and `size` is 1 to 100, with 20 as
the default.

The last request returns a list with the balances of up to 50 accounts at the same moment. An account
without a wallet is not in the list.

## Request rules

| Field             | Rules                                                                        |
| ----------------- | ---------------------------------------------------------------------------- |
| `Idempotency-Key` | Required header for deposits, transfers and reversals. 1 to 255 visible ASCII characters |
| `referenceId`     | Required UUID chosen by the caller, unique across all transactions           |
| `amount`          | Required, greater than zero, at most two decimal places and 17 digits before them |
| `currency`        | Required, `USD` only                                                         |
| `description`     | Optional, at most 255 characters, no control characters                      |

Unknown fields are rejected. For example, a reversal with an `amount` fails instead
of silently reversing the full sum.

## Idempotency

| Request                                                 | Result                                       |
| ------------------------------------------------------- | -------------------------------------------- |
| Same key, same request, after success                   | Original result, `Idempotent-Replayed: true` |
| Same key, different request                             | `409 IDEMPOTENCY_CONFLICT`                   |
| New key, `referenceId` already used                     | `409 DUPLICATE_REFERENCE`                    |
| Same key, after an error response                       | Processed again as a new request             |

Requests are compared by meaning: JSON formatting and field order do not matter,
and `10` equals `10.00`. Keys do not expire.
[ADR 006](../adr/006-durable-idempotency.md) has the details.

## Errors

Errors use the same `application/problem+json` format as the
[account service](account-service.md#errors). Use `code` in client logic.

| Status | Code                          | Meaning                                                      |
| ------ | ----------------------------- | ------------------------------------------------------------ |
| 400    | `VALIDATION_FAILED`           | A field, parameter, header or ID is missing, invalid or unknown |
| 400    | `MALFORMED_REQUEST`           | The body is missing or is not valid JSON                     |
| 400    | `INVALID_AMOUNT`              | The amount breaks the rules above                            |
| 400    | `UNSUPPORTED_CURRENCY`        | The currency is not `USD`                                    |
| 400    | `SAME_ACCOUNT_TRANSFER`       | Source and destination are the same                          |
| 404    | `ACCOUNT_NOT_FOUND`           | The account service does not know the account                |
| 404    | `LEDGER_ACCOUNT_NOT_FOUND`    | The account has no ledger wallet                             |
| 404    | `TRANSACTION_NOT_FOUND`       | No transaction has this ID or reference                      |
| 409    | `IDEMPOTENCY_CONFLICT`        | The key was used for a different request                     |
| 409    | `DUPLICATE_REFERENCE`         | The reference was used with another key                      |
| 409    | `ALREADY_REVERSED`            | The transaction was already reversed                         |
| 422    | `ACCOUNT_FROZEN`              | An account in the deposit or transfer is not active          |
| 422    | `INSUFFICIENT_FUNDS`          | The debited account does not have enough money               |
| 422    | `BALANCE_LIMIT_EXCEEDED`      | The new balance would be too large to store                  |
| 422    | `REVERSAL_NOT_ALLOWED`        | The transaction is itself a reversal                         |
| 503    | `ACCOUNT_SERVICE_UNAVAILABLE` | The account could not be checked, so nothing was posted      |
| 503    | `LEDGER_BUSY`                 | The posting kept conflicting with others and was rolled back |
| 500    | `INTERNAL_ERROR`              | Unexpected error; details are only in the service log        |

Retry a `503`, a `500` or a lost response with the same key and the same body. If the
first attempt did commit, the retry returns its result.

`X-Correlation-Id` is accepted from the caller or generated, returned in the response, logged
and included in the event.

## Events

Every posting is announced as a [ledger event](../architecture/kafka-event-contracts.md#ledger-events).
