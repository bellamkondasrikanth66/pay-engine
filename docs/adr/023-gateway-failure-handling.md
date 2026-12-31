# ADR 023: Failure handling in the gateway

- **Status:** Accepted
- **Date:** 2026-12-30

## Context

If a service does not answer, the gateway cannot know whether the request had an effect. A payment that is
reported as failed might be complete, and a second attempt with another key would pay twice.
[ADR 009](009-ambiguous-outcome-recovery.md) solves this between the services. The gateway must not
undo that.

## Decision

- **Send once.** The gateway never repeats a request, whatever its method. Reactor Netty repeats a request
  by default if a kept connection breaks, so this is switched off.
- **Say what is known.** Errors of requests that change something carry `outcome`. It is `NOT_PERFORMED` only
  if the request was certainly not sent. Everything unclear is `UNKNOWN`, with the advice to repeat it with
  the same idempotency key.
- **Never invent an answer.** There are no fallbacks and no cached responses.
- **Never invent a key.** A key that the gateway created would not protect a client that repeats its request.
- **Wait longer than the payment service.** Its own answer is better than a timeout.
- **One circuit breaker for each service.** Only missing answers count. Rejections and errors that a service
  reports do not.
- **Complete requests only.** The gateway receives the whole body before it contacts Redis or a service.

## Alternatives considered

### Retry reads

It is safe and would hide short interruptions. It also multiplies the load on a service that is already
struggling. Clients can repeat reads themselves.

### Retry payments that have an idempotency key

It would be safe if the payment service works as designed. The gateway would then depend on this for every
payment, and a client would wait even longer without knowing why.

### Count `5xx` answers as failures

This is the usual rule. The payment service answers `503` when the ledger is down, after it has stored that no
money moved. An open circuit would then also block looking at payments, which still works.

### The circuit breaker filter of Spring Cloud Gateway

It turns failures into generic errors or fallbacks and counts by status. Using Resilience4j directly keeps
the reason, which decides about `outcome`.

## Consequences

**Benefits**

- A client always knows whether it may start again or has to ask with the same key.
- A failing service does not slow down requests to the others.

**Costs**

- Clients have to repeat requests themselves and need the [rules](../api/frontend-integration.md#pay) for it.
- A payment can take up to 25 seconds before the client gets an error.
- Each gateway instance learns separately that a service is down.
- Bodies are held in memory. They are limited to 16 KB.
