# Reconciliation service API

The reconciliation service reports whether payments and the ledger agree. It never changes
either. [Financial reconciliation](../architecture/financial-reconciliation.md) explains the rules,
types and results.

- **Base URL:** `http://localhost:8086`
- **Swagger UI:** <http://localhost:8086/swagger-ui.html>
- **OpenAPI:** <http://localhost:8086/v3/api-docs>

| Method | Path                                             | Purpose                                | Operator |
| ------ | ------------------------------------------------ | -------------------------------------- | -------- |
| `GET`  | `/api/v1/reconciliation/summary`                 | Current state in numbers               |          |
| `GET`  | `/api/v1/reconciliation/runs`                    | List runs                              |          |
| `GET`  | `/api/v1/reconciliation/runs/{id}`               | Get a run and its progress             |          |
| `POST` | `/api/v1/reconciliation/runs`                    | Request a run                          | Yes      |
| `GET`  | `/api/v1/reconciliation/findings`                | List confirmed differences             |          |
| `GET`  | `/api/v1/reconciliation/findings/{id}`           | Get a finding with its evidence        |          |
| `GET`  | `/api/v1/reconciliation/cases`                   | List cases                             |          |
| `GET`  | `/api/v1/reconciliation/cases/{id}`              | Get a case                             |          |
| `GET`  | `/api/v1/reconciliation/cases/{id}/history`      | List everything that happened in a case |         |
| `POST` | `/api/v1/reconciliation/cases/{id}/investigation` | Take on a case                        | Yes      |
| `POST` | `/api/v1/reconciliation/cases/{id}/notes`        | Add a note                             | Yes      |
| `POST` | `/api/v1/reconciliation/cases/{id}/recheck`      | Ask both services again                | Yes      |
| `POST` | `/api/v1/reconciliation/cases/{id}/acknowledgement` | Accept an exception without financial effect | Yes |

Requests that change something need [operator mode](operator-review.md#enable-operator-mode). Reading
has no authentication and is intended for local use only.

## Try it

Start the payment, ledger and reconciliation services as described in the
[README](../../README.md#getting-started). The first start requests a full run by itself.

```bash
RECONCILIATION=http://localhost:8086/api/v1/reconciliation

curl -s "$RECONCILIATION/runs?size=1" | jq '.content[0]'
```

```json
{
  "id": "8d5b1075-b85b-444a-85e7-5aac2afd89bc",
  "type": "FULL",
  "trigger": "SCHEDULE",
  "requestedBy": null,
  "status": "COMPLETED",
  "result": "DISCREPANCIES",
  "scanFrom": null,
  "cutoff": "2026-12-30T23:33:09.950744Z",
  "phase": "DONE",
  "counts": {
    "paymentsScanned": 62,
    "transactionsScanned": 70,
    "paymentsExamined": 62,
    "transactionsExamined": 70,
    "matched": 73,
    "expected": 55,
    "pending": 0,
    "inconclusive": 0,
    "discrepancies": 4,
    "findingsRechecked": 0
  },
  "notExamined": 0,
  "openFindings": 4,
  "acknowledgedFindings": 0,
  "errorCode": null,
  "errorDetail": null,
  "createdAt": "2026-12-30T23:33:09.950744Z",
  "startedAt": "2026-12-30T23:33:09.974834Z",
  "finishedAt": "2026-12-30T23:33:12.010319Z",
  "durationMs": 2035
}
```

`COMPLETED` says that everything was examined. Whether it fits together is in
[`result`](../architecture/financial-reconciliation.md#results).

### Look at differences

If you followed the [ledger guide](ledger-service.md#try-it), it left a reversed transfer that no
payment knows:

```bash
curl -s "$RECONCILIATION/findings?type=UNMATCHED_LEDGER_TRANSFER" \
  | jq '.content[] | {severity, status, amount, expected, observed, acknowledgeable}'
```

```json
{
  "severity": "LOW",
  "status": "CONFIRMED",
  "amount": 200.00,
  "expected": "A payment that knows this transfer",
  "observed": "TRANSFER a801e223-c04a-472c-a850-10d0180d3e8e of 200.00 USD, which no payment knows; exactly reversed by 1550c38d-32bb-47e6-83ad-aed25622c69a",
  "acknowledgeable": true
}
```

| `status`       | Meaning                                                      |
| -------------- | ------------------------------------------------------------ |
| `CONFIRMED`    | Both services still show the difference                      |
| `ACKNOWLEDGED` | Still there, but an operator accepted it                     |
| `RESOLVED`     | The services no longer show it                               |

A difference that returns opens the same finding again and increases `occurrences`.

### Work on a case

Define `operator` as in the [review guide](operator-review.md#try-it). Investigating and
acknowledging need the case's `version`, so that nobody decides about something that has changed
since they looked at it:

```bash
CASE=$(curl -s "$RECONCILIATION/cases?type=UNMATCHED_LEDGER_TRANSFER&status=OPEN&size=1" | jq -r '.content[0].id')

act() {
  version=$(curl -s "$RECONCILIATION/cases/$CASE" | jq .version)
  case $1 in investigation | acknowledgement) field=", \"version\": $version" ;; *) field= ;; esac
  operator -X POST "$RECONCILIATION/cases/$CASE/$1" -H 'Content-Type: application/json' \
    -d "{\"actionId\": \"$(uuidgen)\", \"reason\": \"$2\"$field}"
}

act investigation "Looking for the origin of this transfer" | jq '{reference, status}'
act notes "Created with the examples of the ledger guide" | jq '{reference, status}'
act recheck "Confirm that the evidence is current" | jq '{reference, status}'
curl -s "$RECONCILIATION/cases/$CASE/history" | jq '.[] | {type, operator, detail}'
```

A case is resolved only [by evidence](../architecture/financial-reconciliation.md#cases). There is
no request that sets `RESOLVED`.

Accepting the exception is a decision that stays in the history:

```bash
act acknowledgement "Example from the documentation, reversed completely" \
  | jq '{status, resolution, finding: .finding.status}'
```

```json
{
  "status": "ACKNOWLEDGED_EXCEPTION",
  "resolution": "NO_FINANCIAL_EFFECT",
  "finding": "ACKNOWLEDGED"
}
```

### Request a run

```bash
operator -X POST "$RECONCILIATION/runs" -H 'Content-Type: application/json' \
  -d "{\"actionId\": \"$(uuidgen)\", \"type\": \"INCREMENTAL\", \"reason\": \"Check after the outage\"}" \
  | jq '{id, type, status}'
```

The answer is `202 Accepted` with a `Location`, because a run works in the background. While one is
active, another request gets `409 RUN_ALREADY_ACTIVE`.

### Summary

```bash
curl -s "$RECONCILIATION/summary" | jq
```

| Field                        | Meaning                                                                |
| ---------------------------- | ---------------------------------------------------------------------- |
| `paymentsExamined`, `ledgerTransactionsExamined` | Records with a result                              |
| `matchedPayments`, `matchedReversals` | Records that agree in both services                           |
| `expectedWithoutCounterpart` | Deposits, and payments that moved no money                             |
| `pendingVerification`        | Not finished, not verified yet or without a clear answer               |
| `confirmedDiscrepancies`     | Findings with the status `CONFIRMED`                                   |
| `highSeverityFindings`       | Those of them that are `HIGH` or `CRITICAL`                            |
| `acknowledgedExceptions`     | Findings that an operator accepted                                     |
| `openCases`                  | Cases that are neither resolved nor acknowledged                       |
| `amountsUnderInvestigation`  | Sum for each currency. Findings about the same money count once        |
| `lastSuccessfulRunAt`, `lastFullRunAt`, `latestRunResult` | Partial and failed runs do not count as successful |
| `ledger`                     | The ledger's own check: funding, customer balances and whether it is consistent |

These are the results of the latest verifications. An amount under investigation is not a loss.

## Filters

All lists accept `page`, `size` (1 to 100, default 20), `from` and `to`. Entries with the
same sort value are ordered by ID.

| List       | Filters                                                                                | `sort`                                             |
| ---------- | -------------------------------------------------------------------------------------- | -------------------------------------------------- |
| `runs`     | `type`, `status`, `result`                                                             | `createdAt`                                        |
| `findings` | `status`, `severity`, `type`, `paymentId`, `paymentReference`, `ledgerTransactionId`   | `firstDetectedAt`, `lastVerifiedAt` or `amount`    |
| `cases`    | `status`, `severity`, `type`, `paymentReference`                                       | `openedAt` or `updatedAt`                          |

The newest entries come first unless `,asc` is added.

## Operator requests

| Field      | Used by                             | Rules                                            |
| ---------- | ----------------------------------- | ------------------------------------------------ |
| `actionId` | All                                 | A new random UUID for every decision             |
| `reason`   | All                                 | Required, at most 255 characters, kept permanently |
| `version`  | `investigation`, `acknowledgement`  | The version of the case that you have seen       |
| `type`     | `runs`                              | `FULL` or `INCREMENTAL`                          |

Repeating a request with the same `actionId` does nothing. The answer then has the header
`Idempotent-Replayed: true`.

## Errors

Errors use the same format as the [payment service](payment-service.md#errors).

| Status | Code                             | Meaning                                                     |
| ------ | -------------------------------- | ----------------------------------------------------------- |
| 400    | `INVALID_RECONCILIATION_REQUEST` | A field or parameter is invalid                             |
| 401    | `OPERATOR_CREDENTIALS_REQUIRED`  | No credentials, or wrong ones                               |
| 403    | `OPERATOR_MODE_DISABLED`, `OPERATOR_ACCESS_LOCAL_ONLY` | See [operator review](operator-review.md#errors) |
| 404    | `RUN_NOT_FOUND`, `FINDING_NOT_FOUND`, `CASE_NOT_FOUND` | It does not exist                     |
| 409    | `RUN_ALREADY_ACTIVE`             | Wait until the active run has ended                         |
| 409    | `CASE_VERSION_CONFLICT`          | The case has changed. Read it again                         |
| 409    | `CASE_STATUS_CONFLICT`           | The case's status does not allow this                       |
| 409    | `ACKNOWLEDGEMENT_NOT_ALLOWED`    | The finding may affect a balance, or the case is closed     |
| 409    | `OPERATOR_ACTION_CONFLICT`       | The action ID was used for a different request              |
| 503    | `VERIFICATION_UNAVAILABLE`       | A service did not answer, so nothing was decided            |
| 503    | `RECONCILIATION_SERVICE_BUSY`    | A lock was not available in time. Repeat the request        |
