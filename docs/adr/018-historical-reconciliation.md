# ADR 018: Historical reconciliation

- **Status:** Accepted
- **Date:** 2026-12-30

## Context

Events show what happens now. They do not cover payments from before Kafka was introduced, events
older than the retention of 7 days, or changes that were made without an event. To say that
everything fits together, someone has to look at everything.

A scan of everything takes time. Services can fail halfway, new payments keep arriving, and the
worker can crash. A run that stops early must not look like a run without findings.

## Decision

The service carries out **runs** that read both services through read-only verification APIs.

- **Pages by position.** A page starts after the last row of the previous one, ordered by time and
  ID. New rows do not move the others, and each page is found through an index.
- **A fixed cutoff.** Records after the start of the run belong to the next one.
- **Progress in the database.** Records, counters and position are stored in one transaction. An
  interrupted run continues at the same page.
- **One run at a time,** guaranteed by a unique index. A lease shows which worker has it.
- **Two types.** An incremental run reads recent changes with an overlap of five minutes. A full run
  reads everything and also verifies known records that were not returned.
- **Honest results.** `COMPLETED` means that everything was examined, and a separate result
  says whether it fits. A check constraint refuses a clean result if anything was left out.
- **The ledger checks itself** on request: balances against entries, debits against credits, and
  customer balances against deposits. It answers from one consistent snapshot.

## Alternatives considered

### Page numbers

They are simple. But a payment that is added or changed during the scan moves the others, and
records are then skipped or read twice.

### Reading Kafka from the beginning

Kafka keeps events for 7 days, and older records never had any. An event also says only what was
announced and not what is stored.

### Keeping progress in memory

It would be less code. After a crash, the run would start again, and an unstable service could
prevent it from ever finishing.

### A scheduler such as Quartz

It coordinates several instances. A unique index and a lease do the same here without a further
dependency.

## Consequences

**Benefits**

- Records from every phase of the project are covered, also those without events.
- The memory needed does not depend on the number of records.
- An outage leads to an incomplete run and never to false findings.

**Costs**

- The payment and ledger services have additional internal APIs and indexes.
- A full run reads everything again. With millions of records it would need to be limited to open periods.
- The integrity check reads the whole journal.
