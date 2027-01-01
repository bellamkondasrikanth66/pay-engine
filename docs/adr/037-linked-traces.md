# ADR 037: Linked traces for asynchronous work

- **Status:** Accepted
- **Date:** 2026-12-31

## Context

A payment calls three services and waits for them. Its events are published later, read by other services, and may be
followed by a recovery minutes afterwards. If all of that were one trace, a payment would seem to last until its last
notification.

## Decision

- **Work that somebody waits for is a child span.** That includes every HTTP call between the services, which carry the
  standard header `traceparent`.
- **Work that happens later is a trace of its own with a link to its cause:** publishing an event, handling it,
  recovering a payment and running a simulation.
- **The cause is stored with the work.** The tables of payments, refunds, outbox events and simulation runs have an
  optional column `trace_parent`. It therefore survives a restart, like the work itself. It is empty if the cause was
  not recorded, and nothing ever depends on it.
- **What follows from a recorded request is recorded as well.** Otherwise most stories would end in the middle.
- **The gateway starts every trace.** It ignores `traceparent` from outside, so that nobody can decide what is recorded
  or connect requests to a foreign trace.
- **Spans contain no content.** The exporter of each service removes addresses with IDs, messages of errors and stack
  traces. Names, amounts, keys and credentials are never added. SQL statements have no spans.

Correlation IDs stay as they are. Every request has one, recorded or not. Logs contain both.

## Alternatives considered

### Kafka's instrumentation in Spring

It continues the trace of the producer. The consumer then looks like a part of the request.

### Keeping the context in memory

It works for a thread pool. It does not work for an outbox that another process empties after a restart.

## Consequences

- To follow a payment completely, a reader opens the links in Tempo or searches the logs for the correlation ID.
- Four tables have a column that exists only for diagnosis.
