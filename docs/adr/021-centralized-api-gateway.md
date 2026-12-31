# ADR 021: Centralized API gateway

- **Status:** Accepted
- **Date:** 2026-12-30

## Context

Clients had to know the addresses of six services. Each service also has endpoints that no client may
reach: ledger postings, operator decisions, fraud rules and actuators. The web frontend needs one
address and rules for browsers.

## Decision

One gateway, built with Spring Cloud Gateway (WebFlux), is the entrance for all clients.

- **Allowlist.** Each approved endpoint is listed in code with its method, exact path, service and quota.
  Everything else is `404`, so a new endpoint of a service is unreachable until somebody adds it.
- **No business logic.** The gateway has no database, does not calculate and does not cache. Answers of
  the services pass unchanged.
- **Headers by allowlist.** Only four request headers reach a service. Credentials of operators, claimed
  identities and forwarded addresses do not.
- **Two barriers for operator functions.** They are not on the list, and they refuse every request with the
  `Via` header that the gateway adds.
- **Internal traffic stays direct.** Services call each other without the gateway, so its outage cannot
  interrupt a payment in progress.
- **Local only.** Without authentication, the gateway listens on `127.0.0.1`.

## Alternatives considered

### Routes with wildcards, and a list of exceptions

`/api/v1/payments/**` is shorter. A forgotten exception would publish an endpoint, and nobody would notice.

### Routes in the configuration

They could change without a new build, also by mistake. The list is a security rule, so it is reviewed and
tested as code.

### A separate product such as NGINX or Kong

Both are mature. The rules for ambiguous payments and for quotas would need scripts in another language,
outside the build and the tests of this project.

### The servlet version of Spring Cloud Gateway

It would match the other services. Each waiting request would occupy a thread, and the gateway mostly waits.

### A gateway that combines answers for the frontend

Fewer requests for a dashboard, but the gateway would have to know what the data means.

## Consequences

**Benefits**

- One address, one error format and one place for limits and browser rules.
- What is reachable from outside can be read in one file.

**Costs**

- Clients depend on one more process and on Redis.
- A new public endpoint needs a change in two modules.
- Reactive code is harder to read and debug than the code of the other services.
- The gateway does not know who a client is. Authentication is a later decision.
