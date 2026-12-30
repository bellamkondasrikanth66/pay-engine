# ADR 001: Microservices architecture

- **Status:** Accepted
- **Date:** 2026-12-29

## Context

PayEngine covers several areas with different needs. The ledger requires strict
consistency, payment processing coordinates several steps, and notifications can
run later without affecting a payment.

The project also exists to explore distributed systems problems such as partial
failure, duplicate delivery and consistency across services. These problems do
not arise in the same way within a single process.

## Decision

Build PayEngine as seven independently deployable Spring Boot services in one
repository.

- Each service owns its data, and no database tables are shared.
- Services use HTTP when they need an immediate answer and Kafka events when
  they do not.
- A Maven parent project manages dependency versions for every service.
- Services do not share a library of domain classes, because it would couple
  their releases.

## Alternatives considered

### Modular monolith

One application with strict internal modules would be simpler to build, deploy
and keep consistent. It would be the better starting point for a small team whose
only goal was to deliver these features. It was rejected because it would avoid
the distributed systems problems this project sets out to address.

### One repository per service

This would enforce separation more strongly. It would also make changes that span
services harder to review and require version management across repositories,
with little benefit for a single maintainer.

## Consequences

**Benefits**

- A failure in notifications or reconciliation does not stop payments.
- Financial logic is isolated in one service with a small, testable scope.
- Services can be deployed and scaled separately.

**Costs**

- No transaction can span services, so idempotency, an outbox and reconciliation
  are necessary.
- Network calls add latency and new ways to fail.
- Running the whole system locally requires more processes and infrastructure.
- Sharing a parent project means that a framework upgrade affects every service
  at once.
