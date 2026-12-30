# ADR 013: Rule-based fraud detection

- **Status:** Accepted
- **Date:** 2026-12-30

## Context

Payments should be checked for suspicious patterns before money moves. A decision that stops
someone's payment has to be explainable, also months later. Thresholds change more often than
code. PayEngine is a simulator and has no real fraud data.

## Decision

Use a fixed set of rules in Java with configuration in PostgreSQL.

- Each rule is a class behind a common interface. It has typed thresholds, which are checked
  before they are stored.
- Triggered rules add points to a score from 0 to 100. Three fixed bands lead to `ALLOW`,
  `REVIEW` and `BLOCK`. A rule can also block on its own.
- Every change of a rule creates an immutable version. An assessment stores the versions it
  used and the result of every rule.
- Changing rules is possible only with the `local` profile, until there is authentication.

[Risk scoring](../architecture/risk-scoring.md) lists the rules.

## Alternatives considered

### Machine learning

It needs labelled data, which does not exist here. A model trained on invented data would
suggest an accuracy that nobody has measured, and its decisions are harder to explain.

### A rule language or scripts in the database

New rules would need no deployment. But expressions from a database are code that is not
reviewed or tested, and they may be able to do more than intended.

### Thresholds in configuration files

A change would need a restart. The file would not show who had applied which value when.

### Stopping at the first rule that blocks

It saves little and hides the other reasons.

## Consequences

**Benefits**

- Every decision can be explained and repeated.
- Thresholds change without a deployment and without affecting earlier decisions.
- Rules can be tested without a database.

**Costs**

- A new kind of rule needs a release.
- Rules recognise only what someone thought of. Points and thresholds are judgement, and here
  they are only demonstration values.
- The bands are fixed in the code and the database.
