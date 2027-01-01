# ADR 045: A limit for simultaneous requests

- **Status:** Accepted
- **Date:** 2027-01-01

## Context

[Quotas](022-redis-rate-limiting.md) count requests over time, for each visitor. They do not help if many visitors send
allowed requests at the same moment, or if a slow service lets requests pile up. Each waiting request needs memory and
perhaps a database connection, until nothing works.

## Decision

- **The gateway counts requests in progress,** all together and for each visitor, and refuses the next one at once.
- **Refused means: not sent.** The answer `503 OVERLOADED` is a promise that nothing happened.
- **A quarter of the places is reserved for changes.** A payment, and above all its repetition, matters more than a list.
- **No queue.** It would hide the overload, and its requests would be repeated by impatient people anyway.
- **In the memory of the gateway.** It concerns this program and this moment, and must work without Redis too.

## Alternatives considered

- **Only in Nginx:** knows addresses, but neither visitors nor the difference between reading and paying.
- **Bulkheads for each service:** more exact, and six more numbers to choose. All services share one small computer anyway.
- **Adapting the limit to the speed** (as in Netflix's concurrency limits): clever, and hard to explain when somebody is
  refused.

## Consequences

- The values are estimates from a laptop, see [Resource protection](../deployment/resource-protection.md).
- With several gateways, each one would have its own limit.
