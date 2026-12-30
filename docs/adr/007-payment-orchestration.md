# ADR 007: Payment orchestration

- **Status:** Accepted
- **Date:** 2026-12-29

## Context

A payment needs an account check, a ledger transfer and a stored result. These involve
three databases, so no single transaction can cover them, and the process can stop between
any two steps.

## Decision

The payment service orchestrates each payment as a stored state machine.

- The payment, the client's key and the identifiers for the ledger are committed before
  any other service is called.
- Each status change is a short local transaction that also writes a history entry.
- `PROCESSING` is stored before the ledger request is sent. The status alone then shows
  whether money might have moved.
- No transaction is open during an HTTP call.
- The client's request runs the workflow directly and usually gets the final result. If
  the payment is not finished, the client gets `202` and recovery continues.
- Recovery runs the same code as the first attempt, starting from the stored status.
- Payments and refunds share this workflow and differ only in what they send and expect.

The payment service checks accounts before the ledger does. This gives precise errors and
avoids ledger requests that cannot succeed. The ledger still makes the final decision.

## Alternatives considered

### Two-phase commit

It would make the steps atomic, but every service would have to support it, and one
unavailable participant would block the others while they hold locks.

### Choreography with events

Services could react to each other's events. The state of a payment would then be spread
over several services, and customers would wait longer for an answer. Events suit
followers such as notifications better, and [ADR 010](010-kafka-event-streaming.md) uses them
for that.

### A workflow engine

An engine such as Temporal solves these problems in general. For one workflow with few
steps, it would add infrastructure and hide the behaviour that this project is meant to
show.

### Processing everything in the background

The API could always answer `202`. This would be simpler, but clients would have to poll
even though most payments finish within a second.

### Resilience4j

It was considered and not added. Automatic retries inside an HTTP client are dangerous for
financial requests, and the stored retries already include backoff and limits. A circuit
breaker would save some waiting during an outage. Timeouts are short and the worker
processes one item at a time, so the benefit is small so far.

## Consequences

**Benefits**

- A crash at any point leaves a state from which work can continue.
- The complete history of a payment is in one place.

**Costs**

- A successful payment needs at least four local transactions and three HTTP calls.
- During an outage of the ledger, a client's request can take up to 17 seconds before it
  gets a `202`.
- The payment service must be changed whenever a step is added, such as a fraud check.
