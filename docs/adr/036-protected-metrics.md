# ADR 036: Protected metrics

- **Status:** Accepted
- **Date:** 2026-12-31

## Context

Metrics tell an attacker how many payments fail and when a limit is reached. Until now, only requests from the same
computer could read them. Prometheus runs in a container, and in a future deployment on another host, so it is not
such a request.

## Decision

- **A collector has a token of its own,** `METRICS_TOKEN`, with at least 32 random characters. It opens
  `GET /actuator/prometheus` and nothing else. The secrets of the services do not open it. Without the setting, no
  collector is accepted.
- **On a server, nobody reads metrics without the token.** With `LOCAL_DEVELOPMENT_ACCESS=true`, direct requests from
  the developer's own computer still can, as they can [everything else there](027-authenticated-service-calls.md).
- **The services keep listening on this computer only.** Docker Desktop forwards `host.docker.internal` to it, so a
  container can reach them without another open address.
- **The gateway also refuses a collector that comes through a proxy.** On a server, every visitor does. The token alone
  would not help somebody who found it.
- **The metrics have no route.** The gateway has never forwarded `/actuator` to a service, and the services are not
  reachable from outside.
- Only `health`, `metrics` and `prometheus` exist. Health without details is the only one that needs no credentials.
- **Liveness depends on nothing else.** Readiness includes the own database, and Redis for the gateway. An outage
  therefore stops requests, and never causes restarts that would not help.

## Alternatives considered

### A separate port for management

It would separate the metrics more strictly, and it would start a second web server in each of seven services. The
addresses are private already, and the token is needed in both cases.

### Requests without credentials from Docker's network

Every other container on this computer could then read the metrics too.

## Consequences

- On a developer's computer, a container gets `401` without the token. Docker Desktop delivers its requests from the
  computer's own address, though, so one that pretends to ask for `localhost` is treated like a local program. Only run
  containers that you trust next to `LOCAL_DEVELOPMENT_ACCESS=true`.
- Prometheus uses the threads of the application. A service that has no free thread does not answer Prometheus either,
  which the alert `ServiceDown` reports.
- The token is sent without encryption, like the secrets of the services. Both need a private network or TLS.
