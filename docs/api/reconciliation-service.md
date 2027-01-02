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
| `GET`  | `/api/v1/reconciliation/findings`                | List differences and unclear records   |          |
| `GET`  | `/api/v1/reconciliation/findings/{id}`           | Get a finding with its evidence        |          |
| `GET`  | `/api/v1/reconciliation/cases`                   | List cases                             |          |
| `GET`  | `/api/v1/reconciliation/cases/{id}`              | Get a case                             |          |
| `GET`  | `/api/v1/reconciliation/cases/{id}/history`      | List everything that happened in a case |         |
| `POST` | `/api/v1/reconciliation/cases/{id}/investigation` | Take on a case                        | Yes      |
| `POST` | `/api/v1/reconciliation/cases/{id}/notes`        | Add a note                             | Yes      |
| `POST` | `/api/v1/reconciliation/cases/{id}/recheck`      | Ask both services again                | Yes      |
| `POST` | `/api/v1/reconciliation/cases/{id}/acknowledgement` | Accept an exception without financial effect | Yes |
| `GET`  | `/api/v1/reconciliation/cases/{id}/test-runs`    | List registered test runs that name the transaction |  |
| `POST` | `/api/v1/reconciliation/cases/{id}/test-artifact` | Classify a transaction as proven test data | Yes |

Requests that change something need [operator mode](operator-review.md#enable-operator-mode). Reading
needs the [secret of a service that may use the endpoint](../adr/027-authenticated-service-calls.md), or a request from
the same computer in local development (`LOCAL_DEVELOPMENT_ACCESS=true`).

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

This example is about a transfer that no payment knows and that the ledger has reversed. Following
the [ledger guide](ledger-service.md#try-it) creates one like it:

```bash
curl -s "$RECONCILIATION/findings?type=UNMATCHED_LEDGER_TRANSFER" \
  | jq '.content[] | {category, severity, status, amount, expected, observed, acknowledgeable}'
```

```json
{
  "category": "FINANCIAL_DISCREPANCY",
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

Every finding also has exactly one `category`, which decides where the [summary](#summary)
counts it:

| `category`               | Meaning                                                                    |
| ------------------------ | -------------------------------------------------------------------------- |
| `FINANCIAL_DISCREPANCY`  | Open. Both services confirm that something does not fit                    |
| `INCONCLUSIVE`           | Open. The evidence is missing or contradicts itself, so nothing is known   |
| `HISTORICAL_EXCEPTION`   | Accepted: a transaction without a payment that was undone completely       |
| `VERIFIED_TEST_ARTIFACT` | Accepted: a test run's own report proves that it comes from a test         |
| `RESOLVED`               | The services no longer show it                                             |

### Work on a case

Define `operator` as in the [review guide](operator-review.md#try-it). Investigating,
acknowledging and classifying need the case's `version`, so that nobody decides about something that
has changed since they looked at it:

```bash
CASE=$(curl -s "$RECONCILIATION/cases?type=UNMATCHED_LEDGER_TRANSFER&status=OPEN&size=1" | jq -r '.content[0].id')

act() {
  version=$(curl -s "$RECONCILIATION/cases/$CASE" | jq .version)
  case $1 in investigation | acknowledgement) field=", \"version\": $version" ;; *) field= ;; esac
  operator -X POST "$RECONCILIATION/cases/$CASE/$1" -H 'Content-Type: application/json' \
    -d "{\"actionId\": \"$(uuidgen)\", \"reason\": \"$2\"$field}"
}

act investigation "Checking which payment this belongs to" | jq '{reference, status}'
act notes "No payment or refund names this transfer" | jq '{reference, status}'
act recheck "Confirm that the evidence is current" | jq '{reference, status}'
curl -s "$RECONCILIATION/cases/$CASE/history" | jq '.[] | {type, operator, detail}'
```

A case is resolved only [by evidence](../architecture/financial-reconciliation.md#cases). There is
no request that sets `RESOLVED`.

Accepting the exception is a decision that stays in the history. Give only reasons that you have
verified. That a transfer is older than every payment, for example, does not say who made it:

```bash
act acknowledgement "Reversed completely and older than every payment" \
  | jq '{status, resolution, finding: .finding.status}'
```

```json
{
  "status": "ACKNOWLEDGED_EXCEPTION",
  "resolution": "NO_FINANCIAL_EFFECT",
  "finding": "ACKNOWLEDGED"
}
```

### Classify a test artifact

An event can report a transaction that the ledger does not have, because an automated test
published it to the wrong broker. Such a record is `INCONCLUSIVE` and stays so until its origin is
[proven](../architecture/financial-reconciliation.md#verified-test-artifacts). The proof is the XML
report that Maven wrote for that test run. The owner of the database registers it, together with the
tested commit:

```text
$ ./scripts/register-test-run.sh TEST-com.payengine.ledger.posting.IdempotencyIT.xml HEAD
-[ RECORD 1 ]-+------------------------------------------
id            | 1e0f0aca-1075-4ccc-89b8-1c704f192884
test_class    | com.payengine.ledger.posting.IdempotencyIT
started_at    | 2026-12-31 00:29:10.373491+00
registered_at | 2026-12-31 00:39:02.587214+00
transactions  | 19
```

This classifies nothing. For each case, an operator looks at the evidence and decides:

```text
curl -s "$RECONCILIATION/cases/$CASE/test-runs" | jq '.[] | {testRunId, testClass, sourceCommit, matching}'

operator -X POST "$RECONCILIATION/cases/$CASE/test-artifact" -H 'Content-Type: application/json' -d '{
  "actionId": "<new UUID>", "version": <version>, "testRunId": "<ID from above>",
  "reason": "Published by a restarted instance of this test"}'
```

The case then has the status `ACKNOWLEDGED_EXCEPTION` and the resolution `VERIFIED_TEST_ARTIFACT`. An
empty list means that nothing proves the origin. The request then gets
`409 TEST_EVIDENCE_MISSING`, and the record stays inconclusive.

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

Some of its fields:

```json
{
  "clean": false,
  "pendingVerification": 0,
  "confirmedDiscrepancies": 4,
  "inconclusiveRecords": 100,
  "acknowledgedExceptions": 0,
  "acknowledgedTestArtifacts": 0,
  "openCases": 104,
  "amountsUnderInvestigation": [{"currency": "USD", "amount": 400.00}],
  "inconclusiveAmounts": [{"currency": "USD", "amount": 10000.00}]
}
```

**Findings by category.** Every finding is counted in exactly one of these fields, or in none if it
is resolved:

| Field                       | Counts                                         | Its amounts                       |
| --------------------------- | ---------------------------------------------- | --------------------------------- |
| `confirmedDiscrepancies`    | `FINANCIAL_DISCREPANCY`                        | `amountsUnderInvestigation`       |
| `inconclusiveRecords`       | `INCONCLUSIVE`                                 | `inconclusiveAmounts`             |
| `acknowledgedExceptions`    | `HISTORICAL_EXCEPTION`                         | `acknowledgedExceptionAmounts`    |
| `acknowledgedTestArtifacts` | `VERIFIED_TEST_ARTIFACT`                       | `acknowledgedTestArtifactAmounts` |

`highSeverityFindings` are those of the `confirmedDiscrepancies` that are `HIGH` or `CRITICAL`.
Amounts are summed for each currency, and several findings about the same money count
once. An amount under investigation is not a loss, and whether an inconclusive amount moved at
all is unknown.

**Records.** These fields count payments and transactions, not findings:

| Field                        | Meaning                                                                |
| ---------------------------- | ---------------------------------------------------------------------- |
| `paymentsExamined`, `ledgerTransactionsExamined` | Records with a result                              |
| `matchedPayments`, `matchedReversals` | Records that agree in both services                           |
| `expectedWithoutCounterpart` | Deposits, and payments that moved no money                             |
| `pendingVerification`        | Records without a finding that really wait: new, changed, unfinished, or with a difference that may be normal delay |

**Cases.** They show what is left to do, whatever the category. `openCases` therefore contains
the cases of `confirmedDiscrepancies` *and* `inconclusiveRecords`, and must not be added to them:

| Field               | Meaning                                    |
| ------------------- | ------------------------------------------ |
| `openCases`         | Neither resolved nor acknowledged          |
| `resolvedCases`     | Closed by consistent evidence              |
| `acknowledgedCases` | Closed by an operator's acknowledgement    |

**Overall:**

| Field     | Meaning                                                                                   |
| --------- | ----------------------------------------------------------------------------------------- |
| `clean`   | `true` only if [nothing is open, waiting or acknowledged](../architecture/financial-reconciliation.md#when-the-summary-is-clean) |
| `lastSuccessfulRunAt`, `lastFullRunAt`, `latestRunResult` | Partial and failed runs do not count as successful |
| `ledger`  | The ledger's own check: funding, customer balances and whether it is consistent           |

## Filters

All lists accept `page`, `size` (1 to 100, default 20), `from` and `to`. Entries with the
same sort value are ordered by ID.

| List       | Filters                                                                                | `sort`                                             |
| ---------- | -------------------------------------------------------------------------------------- | -------------------------------------------------- |
| `runs`     | `type`, `status`, `result`                                                             | `createdAt`                                        |
| `findings` | `category`, `status`, `severity`, `type`, `paymentId`, `paymentReference`, `ledgerTransactionId`   | `firstDetectedAt`, `lastVerifiedAt` or `amount`    |
| `cases`    | `status`, `severity`, `type`, `paymentReference`                                       | `openedAt` or `updatedAt`                          |

The newest entries come first unless `,asc` is added.

## Operator requests

| Field      | Used by                             | Rules                                            |
| ---------- | ----------------------------------- | ------------------------------------------------ |
| `actionId` | All                                 | A new random UUID for every decision             |
| `reason`   | All                                 | Required, at most 255 characters, kept permanently. At least 20 for `test-artifact` |
| `version`  | `investigation`, `acknowledgement`, `test-artifact` | The version of the case that you have seen |
| `testRunId` | `test-artifact`                    | A registered test run whose report names the transaction |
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
| 409    | `CLASSIFICATION_NOT_ALLOWED`     | A service knows the record, or the finding is a financial discrepancy |
| 409    | `TEST_EVIDENCE_MISSING`          | The report of this test run does not prove where the transaction comes from |
| 409    | `OPERATOR_ACTION_CONFLICT`       | The action ID was used for a different request              |
| 503    | `VERIFICATION_UNAVAILABLE`       | A service did not answer, so nothing was decided            |
| 503    | `RECONCILIATION_SERVICE_BUSY`    | A lock was not available in time. Repeat the request        |
