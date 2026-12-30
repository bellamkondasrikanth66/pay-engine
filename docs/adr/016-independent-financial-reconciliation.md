# ADR 016: Independent financial reconciliation

- **Status:** Accepted
- **Date:** 2026-12-30

## Context

The payment service and the ledger each keep their own data correct. Nothing checks yet that they
agree. A bug, a restored backup or a change by hand could leave a completed payment without a
transfer, or a transfer without a payment, and nobody would notice.

The check itself can also do harm. The two services commit at different times, events are delayed
and services fail. If each of these looked like missing money, people would soon ignore the
reports.

## Decision

A separate service compares both sides and only reports.

- **Independent rules.** It derives from a payment's status what the ledger must contain, and does
  not reuse code of either service. A shared error would otherwise hide itself.
- **Events first, APIs for proof.** Events tell quickly what has changed. A difference becomes a
  finding only if both services confirm it when asked, twice with the same result, after a grace
  period.
- **An event alone is not proof.** Copies are sufficient only if both services reported the same
  thing. A record without a counterpart, such as a deposit, is confirmed with its service.
- **No answer means no result.** An outage delays a verification and never creates a finding.
- **Only stable identifiers connect records.** Amounts and times never do.
- **No repairs.** The service has no way to change a payment or a posting. Corrections use the
  workflows of the service that owns the data.
- **Evidence closes a case,** not a click. The only decision left to a person is to accept an
  exception without any effect on balances.

## Alternatives considered

### Reading both databases directly

One SQL query could compare everything. But it would bypass
[database ownership](003-service-database-ownership.md), break with every change of a schema, and
there would still be no common snapshot of two databases.

### Kafka Streams

It joins two topics within a time window. But a missing event would look like a missing posting,
records from before Kafka would stay invisible, and the state would need another store.

### Checks inside the payment service

It knows its payments best. But it would judge its own work, and it cannot see transfers that it
does not know.

### Automatic correction

Reversing an unmatched transfer looks tempting. If the reason is only a late event, it takes
money from the wrong person, and it destroys the evidence.

## Consequences

**Benefits**

- Differences are found within minutes if an event announced them, and by the next full run otherwise.
- False alarms are rare, and a report without findings means something.
- Payments do not depend on the reconciliation service in any way.

**Costs**

- The rules for payments exist twice, by design. A new payment status has to be added here too.
- Confirming deposits and rejected payments costs a request each.
- There is no snapshot across both services. The grace period and the second look reduce this
  problem but do not remove it.
- Someone has to look at the findings.
