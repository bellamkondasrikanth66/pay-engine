# Distributed tracing

A trace shows which services worked on one request, in which order and for how long. Spring Boot and Micrometer create
the spans, OpenTelemetry sends them with OTLP, and Grafana Tempo stores them. There is no Java agent, and nothing is
measured twice.

Start the services with the profile `observability` and the containers with `./scripts/observability.sh start full`.

## What a trace of a payment looks like

```text
api-gateway: http post                                       the request of the browser
  api-gateway: hmget                                         the session, from Redis
  api-gateway: evalsha                                       the quota, from Redis
  api-gateway: HTTP POST                                     forwarded
    payment-service: http post /api/v1/payments
      payment-service: payment.create
        payment-service: account.validate
          account-service: http get /api/v1/accounts/{id}    twice, for both accounts
        payment-service: fraud.assess
          fraud-service: http post /internal/v1/fraud/assessments
        payment-service: ledger.post
          ledger-service: http post /internal/v1/ledger/transfers
```

![Trace of a payment in Grafana](images/trace-payment.png)

## Where a trace ends, and another one begins

A **child span** is work that the request waits for. A **linked trace** is work that happens later. It has its own
beginning and its own duration, and a link to its cause. [ADR 037](../adr/037-linked-traces.md) explains the decision.

| Step                                     | Connection        | Why                                                                   |
| ---------------------------------------- | ----------------- | --------------------------------------------------------------------- |
| Browser to gateway                       | New trace         | A header `traceparent` from outside is ignored, so nobody can decide what is recorded |
| Calls between services                   | Child             | The caller waits for the answer                                       |
| `outbox.publish`                         | Link              | Published after the commit, possibly after a restart                  |
| `notification.process`, `fraud.record-outcome`, `reconciliation.observe` | Link | Handled later by another service          |
| `payment.recover`, `refund.recover`      | Link              | A worker continues the payment seconds or minutes later               |
| `simulation.execute`, `workspace.prepare` | Link             | The request is answered before the work begins                        |
| `reconciliation.run`, `reconciliation.verify`, `workspace.clean-up` | New trace, without a link | Started by a schedule, and about many records |

Because of this, a payment does not seem to last until its last notification. To see everything that followed, open the
links in Grafana or [search for the correlation ID](centralized-logging.md#searching).

## Spans of PayEngine

| Span                                       | Attributes                                                              |
| ------------------------------------------ | ----------------------------------------------------------------------- |
| `payment.create`                           | `payment.status`, `replayed`, `controlled.failure`                       |
| `refund.execute`                           | `refund.status`, `replayed`                                              |
| `account.validate`, `fraud.assess`, `ledger.post`, `ledger.look-up` | `operation`, `outcome`                         |
| `payment.recover`, `refund.recover`        | The steps that are repeated are its children                             |
| `outbox.publish`                           | `event.type`, `attempt`                                                  |
| `notification.process`, `fraud.record-outcome`, `reconciliation.observe` | `event.type`, `duplicate`                 |
| `reconciliation.run`                       | `type`                                                                   |
| `reconciliation.verify`                    | `subject`                                                                |
| `simulation.execute`                       | `scenario`, `attempt`                                                    |
| `workspace.prepare`, `workspace.clean-up`, `wallet.open` |                                                            |

Every span also has `correlation.id`, which is the ID that the response contains in `X-Correlation-ID`.

## Sampling

One of ten requests is recorded by default. `TRACING_SAMPLING_PROBABILITY=1` records all of them, which is useful to
examine something on this computer. The gateway decides, and every other service follows. Work that follows from a
recorded request is recorded as well, so that its story is complete.

## What is never recorded

Cookies, CSRF tokens, secrets, authorization headers, idempotency keys, bodies, names, amounts, account numbers, query
strings and SQL. The exporter of each service also removes addresses with IDs, messages of errors and stack traces
before anything leaves the process. `correlation.id` is random and opens nothing.

Nobody can use a trace to get around a workspace. Traces are only in Tempo, which has no address for queries outside
of its Docker network.

## Useful searches

In Grafana, open *Explore* and choose Tempo:

| Question                                | TraceQL                                                                 |
| --------------------------------------- | ----------------------------------------------------------------------- |
| One request                             | `{ span.correlation.id = "..." }`                                        |
| Slow payments                           | `{ name = "payment.create" && duration > 1s }`                           |
| Repeated requests                       | `{ name = "payment.create" && span.replayed = "true" }`                  |
| Payments that are held                  | `{ span.payment.status = "FRAUD_REVIEW" }`                               |
| Recoveries                              | `{ name = "payment.recover" }`                                           |
| A scenario of the Simulation Lab        | `{ name = "simulation.execute" && span.scenario = "lost-response" }`     |

![Trace of a recovery in Grafana](images/trace-recovery.png)

## If Tempo does not answer

Nothing happens to any request. A background thread sends the spans. Its queue has room for 1,024 of them, and new ones
are dropped while it is full. A test starts the gateway with a collector that does not exist and proves that.

Logs contain the trace ID of every request, also if the trace was not recorded. Opening such an ID in Tempo finds
nothing.
