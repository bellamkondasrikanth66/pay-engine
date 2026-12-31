# ADR 019: Verified test artifacts

- **Status:** Accepted
- **Date:** 2026-12-30

## Context

A defect let restarted test instances publish their events to the development broker. The
reconciliation service copied transactions from them that the ledger does not have. It rightly
reports them as inconclusive: a ledger that lost a real posting would look exactly the same.

These records can never be resolved by evidence from the two services. They stay open forever and make
it harder to see new problems. But a general way to dismiss findings would also dismiss real ones.

The summary made this worse. It counted inconclusive records both as confirmed discrepancies and as
pending.

## Decision

**Every finding has exactly one category,** which the database derives. The summary counts financial
discrepancies, inconclusive records, historical exceptions and test artifacts separately, each with
its amounts. Cases are a separate dimension.

**A record becomes a `VERIFIED_TEST_ARTIFACT` only by proof of its origin.**

- The proof is the XML report of the test run. It contains the ledger's log with the ID, reference and
  type of every transaction the test has posted.
- The database reads the report itself. Only its owner can register one, together with the tested
  commit. Neither can be changed later.
- A foreign key connects the finding to exactly this transaction in exactly this report.
- The ledger and the payment service are asked again at the moment of the decision. If one of them
  knows the transaction or its reference, the classification is refused.
- An authorized operator decides about each case with a reason. There is no bulk operation.
- Only inconclusive ledger transactions are eligible. A check constraint excludes every financial
  discrepancy.

**Contradicting evidence reopens the case,** also if the record is consistent by then.

**Without a report, the record stays inconclusive.** An open question is better than a guess.

## Alternatives considered

### Recognizing test data by its pattern

Many artifacts have the same amount and type and were published within seconds. Real
transactions can look like this too, and a wrong match would hide lost money.

### Accepting that neither service knows the record

It is necessary but not sufficient. This is also what a lost posting looks like.

### Accepting the broker's metadata

Kafka stores which producer session wrote a record. This shows that records belong together and that
other records do not, but not which program it was. It can support an investigation but does not
name a test.

### An entry by the operator

A free text such as "this was a test" would be quick. The same person would then supply the
proof and decide about it.

### Deleting the events or the findings

The report would look clean. The evidence of a real defect would be gone, and with it every
possibility to notice a mistake.

## Consequences

**Benefits**

- The numbers say what is wrong, what is unknown and what is explained.
- Nothing financial can be dismissed, not even with a valid report.
- Every classification can be checked later, down to the line of the log.

**Costs**

- Maven overwrites its reports. Artifacts whose report is lost stay inconclusive for good.
- Whoever owns the database could register a forged report. The checksum, commit and name of the
  registrar make it traceable but do not prevent it.
- The proof depends on the format of the ledger's log.
