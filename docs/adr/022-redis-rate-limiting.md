# ADR 022: Rate limiting with Redis

- **Status:** Accepted
- **Date:** 2026-12-30

## Context

A client must not be able to flood the services. Several gateways have to share a quota, and simultaneous
requests must not get more than it allows. Payments must not pass unlimited during an outage.

## Decision

- **Token bucket in Redis,** as one Lua script with the clock of Redis. See
  [Distributed rate limiting](../architecture/distributed-rate-limiting.md).
- **Own implementation.** Spring Cloud Gateway's `RedisRateLimiter` was the first choice. In version 5.1.1,
  it admits every request if Redis fails, and this cannot be configured. It also does not report when the
  next request is possible, and it counts time in whole seconds.
- **Fail closed, for reads too.** Without Redis, every request gets `503`.
- **Redis stores nothing of value.** There is no persistence, and a restart only refills the quotas.
- **Few rights.** The gateway's login can run the script on its own keys and nothing else.
- **The connection identifies the client.** Headers never do.

## Alternatives considered

### Limits in the memory of each gateway

No additional system, but each new instance would add another full quota, and each restart would reset it.

### Admit reads without Redis

The dashboard would survive an outage. The gateway would need a second limiter in memory with rules of its
own, and it would be used only in the situation that is tested least. Losing reads for a moment is easier
to understand.

### Admit everything without Redis

This is what the framework does. Whoever can disturb Redis could then switch off all limits.

### Fixed windows

A counter for each minute is simple, but allows twice the quota around the full minute.

### Counters in PostgreSQL

They would be durable, which is not needed, and each read would cause a write to a database. The gateway
should not have a database.

## Consequences

**Benefits**

- Quotas are exact with any number of gateways, also under concurrency.
- Clients learn when the next request is possible.

**Costs**

- Redis is a single point of failure for clients. Payments in progress are not affected.
- Every request waits for one more network call.
- The project has to maintain its own script. It has about 30 lines and is tested with a real Redis.
- People behind the same address share a quota.
