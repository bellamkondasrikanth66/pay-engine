# Simulation API

The endpoints of the [Simulation Lab](../architecture/simulation-lab.md). A page uses them through the
[API gateway](api-gateway.md) with the [session of a visitor](demo-sessions.md). The account service implements them.

| Method | Path                                        | Purpose                                             |
| ------ | ------------------------------------------- | --------------------------------------------------- |
| `GET`  | `/api/v1/simulations`                       | All scenarios, each with the latest result          |
| `GET`  | `/api/v1/simulations/{scenario}`            | One scenario                                        |
| `GET`  | `/api/v1/simulations/{scenario}/recording`  | The recorded demonstration, if there is one         |
| `POST` | `/api/v1/simulations/{scenario}/runs`       | Start a run                                         |
| `GET`  | `/api/v1/simulation-runs`                   | The runs of this workspace, latest first. `page`, `size` up to 50 |
| `GET`  | `/api/v1/simulation-runs/{id}`              | One run with its steps and evidence                 |

No endpoint accepts an amount, an account, a duration or a failure. Scenarios define all of that themselves, and a
request body is ignored.

## Scenarios

`duplicate-payment`, `concurrent-payments`, `insufficient-balance`, `high-value-payment`, `fraudulent-payment`,
`lost-response`, `service-outage`, `delayed-notification`, `payment-refund`, `financial-integrity`

The list also says how many runs the workspace has used and which one is unfinished:

```json
{
  "simulations": [
    {
      "id": "duplicate-payment",
      "title": "Duplicate Payment",
      "category": "PAYMENT_RELIABILITY",
      "concept": "Durable idempotency",
      "executionType": "LIVE",
      "initialBalance": 500.00,
      "amount": 100.00,
      "requests": 5,
      "payments": 1,
      "typicalDurationMs": 700,
      "available": true,
      "unavailableReason": null,
      "hasRecording": false,
      "latestRun": null
    }
  ],
  "usedRuns": 0,
  "maxRuns": 20,
  "unfinishedRunId": null
}
```

`executionType` is `LIVE` or `CONTROLLED_FAILURE`. The fields `description`, `services` and `expectedResults` are
missing in this example.

## Start a run

The request needs an `Idempotency-Key` and, like every change of a visitor, the
[CSRF token and the generation](demo-sessions.md#headers). The gateway accepts only `application/json`, so send `{}`.
The answer comes before the scenario has run:

| Status | Meaning                                                                                  |
| ------ | ---------------------------------------------------------------------------------------- |
| `202`  | The run is stored. `Location` names it                                                   |
| `200`  | An earlier request with the same key has started it. Nothing new happens                 |

Choose a new random key for each click, and the same one if the answer was lost. Then there is never a second run.

## Follow a run

Read the run about once a second until `completedAt` is set.

| Status             | Meaning                                                                   |
| ------------------ | ------------------------------------------------------------------------- |
| `CREATED`          | Waits for a worker                                                        |
| `PREPARING`        | Accounts and virtual money are being prepared                             |
| `RUNNING`          | The scenario is being carried out                                         |
| `VERIFYING`        | The records of the services are being compared with the expectations      |
| `PENDING_RECOVERY` | The result is not known yet. `waitingFor` says why                        |
| `PASSED`           | Every expectation was confirmed                                           |
| `FAILED`           | At least one was contradicted                                             |
| `INCONCLUSIVE`     | There is no proof. `problem` or `evidence.notes` say why                  |

Never show an unfinished or inconclusive run as a success.

| Field                         | Content                                                                              |
| ----------------------------- | ------------------------------------------------------------------------------------ |
| `steps`                       | The timeline. `occurredAt` is the time of the service named in `source`              |
| `correlationId`               | The ID of the run. All services log it                                               |
| `evidence.balances`           | Balances of both accounts at named moments, from the ledger                          |
| `evidence.requests`           | HTTP status, duration and whether a request was recognized as a duplicate            |
| `evidence.payments`, `evidence.ledgerTransactions` | What the services have stored                                   |
| `evidence.expectations`       | `expected`, `actual`, and `CONFIRMED`, `CONTRADICTED` or `NOT_VERIFIED`              |
| `problem.code`                | `TIMED_OUT`, `SERVICE_UNAVAILABLE`, `WORKSPACE_ENDED`, `PAYMENT_LIMIT_REACHED` or `UNEXPECTED_ERROR` |

The simulated payments are in a [workspace of their own](../architecture/simulation-lab.md#isolation). Their IDs are
references only, and `/api/v1/payments/{id}` answers `404` for them.

## Recordings

```json
{
  "version": "0.1.0",
  "commit": "09c8045",
  "capturedOn": "2027-01-01",
  "environment": "Isolated test environment with all services, PostgreSQL, Kafka and Redis",
  "run": { "id": null, "executionType": "RECORDED", "status": "PASSED" }
}
```

`run` has the same fields as a run. `capturedOn` is the day in UTC. A page has to say that this is a recording.

## Errors

| Status | Code                          | Meaning for a page                                                          |
| ------ | ----------------------------- | --------------------------------------------------------------------------- |
| `400`  | `BAD_REQUEST`                 | The key is missing or not valid                                             |
| `404`  | `SIMULATION_NOT_FOUND`        | There is no such scenario                                                   |
| `404`  | `SIMULATION_RUN_NOT_FOUND`    | This workspace has no such run. It may belong to an earlier one             |
| `404`  | `RECORDING_NOT_FOUND`         | A live scenario has no recording                                            |
| `409`  | `SIMULATION_RUNNING`          | Another run has to finish first                                             |
| `409`  | `DEMO_LIMIT_REACHED`          | No runs or payments are left. `detail` explains it                          |
| `409`  | `IDEMPOTENCY_CONFLICT`        | The key belongs to a run of another scenario                                |
| `409`  | `SIMULATION_UNAVAILABLE`      | Switched off here. `detail` says what remains                               |
| `409`  | `SIMULATION_NOT_ALLOWED`      | The development workspace cannot run simulations                            |
| `429`  | `RATE_LIMIT_EXCEEDED`         | `Retry-After` says how long to wait                                         |
| `503`  | `SIMULATION_CAPACITY_REACHED` | Too many visitors simulate at the moment                                    |
| `503`  | `SIMULATION_SERVICE_UNAVAILABLE` | A service that is needed does not answer. Nothing was started            |

Errors of the [session](demo-sessions.md#errors) and the [gateway](api-gateway.md#errors) are possible as well.

## Try it

```bash
GW=http://localhost:8080/api/v1
curl -s -c cookies -X POST "$GW/demo/sessions" -H "Idempotency-Key: $(uuidgen | tr A-Z a-z)" | jq .status
until [ "$(curl -s -b cookies "$GW/demo/sessions/current" | jq -r .status)" = READY ]; do sleep 1; done
SESSION=$(curl -s -b cookies "$GW/demo/sessions/current")
RUN=$(curl -s -b cookies -X POST "$GW/simulations/concurrent-payments/runs" \
  -H 'Content-Type: application/json' -d '{}' \
  -H "Idempotency-Key: $(uuidgen | tr A-Z a-z)" \
  -H "X-CSRF-Token: $(jq -r .csrfToken <<< "$SESSION")" \
  -H "X-Workspace-Generation: $(jq -r .generation <<< "$SESSION")" | jq -r .id)
sleep 5
curl -s -b cookies "$GW/simulation-runs/$RUN" | jq '{status, balances: .evidence.balances, expectations: .evidence.expectations}'
rm cookies
```
