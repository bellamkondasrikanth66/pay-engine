# ADR 034: Controlled failures

- **Status:** Accepted
- **Date:** 2026-12-31

## Context

Three scenarios of the Simulation Lab need something to go wrong: a lost answer from the ledger, a ledger that is not
available, and a late notification. Visitors share the services, so nothing may be stopped or slowed down for
everybody. An endpoint that can cause failures would be a risk in an application that runs on the internet.

## Decision

A failure is a property of **one payment**, which is set when the payment is created and can never change.

| Failure                | What happens, once                                                                   |
| ---------------------- | ------------------------------------------------------------------------------------ |
| `LEDGER_RESPONSE_LOST` | The ledger commits the transfer. The payment service then discards the answer        |
| `LEDGER_UNAVAILABLE`   | The payment service does not call the ledger and continues as if it were unreachable |
| `NOTIFICATION_DELAYED` | The event about the completed payment is published five seconds later                |

- **Only the first attempt is affected.** Recovery never meets a failure, and it is the same recovery that handles real
  ones. Nothing in it knows about simulations.
- **There is no endpoint for it.** The account service sends the header `X-Controlled-Failure` with a payment. The
  payment service accepts it only with the credentials of the account service. The gateway forwards no such header, so
  nobody outside can send it.
- **The choice is a list of three names.** No duration, address or other value can be chosen.
- **Development is excluded** by the service and by a constraint in the database.
- **No lock and no transaction waits.** The delayed event is stored with a later time for its publication, in the same
  way as an event that is tried again. Kafka, its consumers and the events of other payments are not affected.
- **It can be switched off.** With `SIMULATION_CONTROLLED_FAILURES=false`, the account service no longer asks for
  failures, and the three scenarios only show their recorded demonstration.

### Recorded demonstrations

For each of the three scenarios, the repository contains a recording of a real run in an isolated environment, with the
version of the implementation and the date. It has its own endpoint and its own label, and it has no run ID, so it
cannot be mistaken for a run of the visitor.

## Alternatives considered

### A proxy that breaks connections

It is what the integration tests do, and it is closer to a real failure. In a running system, it would stand between
the services for all visitors.

### Pausing a Kafka partition or a consumer

It delays the events of everybody else as well, and if nobody resumes it, for ever.

### A flag in the configuration

It would affect every payment, and it could be left on by mistake.

## Consequences

- The payment service contains three places that exist only for demonstrations. Each of them is one condition, and the
  tests prove who can use them and that other payments are not affected.
- The simulated outage shows how the payment service reacts. It does not prove that it recognizes every kind of network
  failure. The integration tests do that with real broken connections.
