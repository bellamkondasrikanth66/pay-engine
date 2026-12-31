# ADR 032: Limits for demo visitors

- **Status:** Accepted
- **Date:** 2026-12-31

## Context

Everybody can launch the demo without an account. A program could do so again and again, or fill a workspace with
records, on a small server that also runs other projects.

## Decision

| Limit                                   | Default | Where it is enforced                                 |
| --------------------------------------- | ------- | ---------------------------------------------------- |
| Active workspaces                       | 10      | Account service, in a transaction with a lock        |
| Stored workspaces, including ended ones | 60      | The same                                             |
| Launches for each address               | 5/hour  | Gateway, token bucket in Redis                       |
| Resets for each session                 | 3/hour  | Gateway, token bucket in Redis                       |
| Customers of a visitor                  | 20      | Account service, in the transaction that creates one |
| Accounts of a visitor                   | 30      | The same                                             |
| Payments of a visitor                   | 100     | Payment service, in the same way                     |
| Amount of one payment                   | $10,000 | Payment service                                      |
| Requests of each kind                   | various | Gateway, a quota for each workspace                  |

- **Limits that protect storage are in PostgreSQL.** They are counted in the same transaction as the new record, so
  simultaneous requests cannot exceed them, and they survive every restart.
- **Limits for speed are in Redis**, like the existing ones. A restart of Redis gives everybody a fresh quota, which
  the limits in PostgreSQL still bound.
- **Only the visitor counts.** The sample records are created by the account service itself and use nothing up.
  Repeating a payment with the same key does not count either. Development has no limits.
- **The amount limit includes $10,000**, because the fraud engine refuses payments from exactly this amount on, and a
  visitor should be able to see that.

## Alternatives considered

### Count the existing records with each request

It needs no table, but two simultaneous requests would both see 99 payments. Preventing that needs a lock, and the
query becomes slower with every record.

### All limits in the gateway

The gateway sees every request, but it does not know whether a payment was stored, and it forgets its counters when
Redis restarts.

## Consequences

- A token bucket allows the full number at once and then gives one back at a time. After five launches, the next one
  is possible after 12 minutes, so up to ten are possible within the first hour.
- All visitors behind one address, such as an office, share five launches. `DEMO_LAUNCHES_PER_HOUR` changes this.
- When all ten workspaces are in use, the next visitor has to wait until one ends.
