# ADR 005: Financial concurrency control

- **Status:** Accepted
- **Date:** 2026-12-29

## Context

Two transfers may spend from the same account at the same moment. If both read a
balance of $500 before either writes, both can approve spending all of it. Transfers in
opposite directions can also block each other forever if each locks its own source
account first.

## Decision

Use pessimistic row locks in a `READ COMMITTED` transaction.

- **Lock before reading:** a posting locks both balance rows with a PostgreSQL row lock
  before it checks funds. A competing posting waits and then reads the new balance.
- **One order:** balances are always locked in ledger account ID order, regardless of
  who pays whom. Two postings therefore cannot each hold a balance that the other needs.
- **Short transactions:** the account service is called before the transaction opens.
- **Limited waiting:** a lock wait fails after five seconds.
- **Limited retries:** a deadlock, lock timeout or similar conflict is retried as a
  complete new transaction, for three attempts in total with short random pauses. The
  caller then receives `503 LEDGER_BUSY`. Business rejections are never retried.
- **Last defence:** a check constraint rejects negative balances.

### Why `READ COMMITTED` is enough

A posting decides from only two values, the balances, and it holds locks on both from
before it reads them until it commits. Neither can change in between. Uniqueness of keys,
references and reversals comes from unique constraints, which work at every isolation
level.

## Alternatives considered

### Optimistic locking

A version column would detect conflicts at commit and avoid waiting. On a busy account,
most attempts would fail and be retried, which wastes work exactly when load is highest.

### `SERIALIZABLE` isolation

PostgreSQL would detect unsafe interleavings itself. Every transaction would need to
handle serialization failures, and busy accounts would cause many of them. It becomes
attractive if a rule ever depends on rows that are not locked.

### Locks in Redis or in application memory

Memory locks fail with more than one service instance. A Redis lock can expire while its
holder is still working. Database locks belong to the transaction that they protect.

## Consequences

**Benefits**

- An account cannot be overspent, however many requests arrive at once.
- The rules hold for several instances of the service, because the locks are in the
  database.

**Costs**

- Postings to one account run one at a time.
- Every deposit locks the funding account, so all deposits run one at a time. If that
  limits throughput, the funding account can be split into several.

## Verification

The integration tests run against a real PostgreSQL. In one of them, 100 transfers of $10
compete for $500: exactly 50 succeed, 50 are rejected, and the balance ends at zero. Other
tests cover opposite transfers and simultaneous duplicates.
