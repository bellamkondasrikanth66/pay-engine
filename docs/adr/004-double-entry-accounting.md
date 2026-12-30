# ADR 004: Double-entry accounting

- **Status:** Accepted
- **Date:** 2026-12-29

## Context

[ADR 002](002-ledger-as-financial-source-of-truth.md) makes the ledger the only
authority on money. Its schema must explain every balance, expose errors, and stay
correct even if the service has a bug.

## Decision

Record each movement as a journal transaction with one debit and one credit entry of
the same amount.

- **Accounts:** customer wallets are liabilities and the funding account is an asset.
  Simulated deposits debit the funding account, so new money always has a source.
- **Balances:** store the current balance next to the journal and update both in one
  database transaction.
- **Immutability:** posted transactions and entries cannot change. A correction is a
  new transaction with opposite entries.
- **Reversals:** always for the full amount, once per transaction, and never of another
  reversal.
- **Enforcement:** PostgreSQL enforces the financial rules as well as the service. A
  deferred trigger checks at commit that each transaction balances, other triggers
  reject changes to history, and the service's login has no right to make them.

[Double-entry accounting](../architecture/double-entry-accounting.md) describes the
resulting model.

## Alternatives considered

### Signed amounts without debits and credits

One column with positive and negative amounts that add up to zero is simpler. Debits
and credits follow established accounting practice, and they keep every amount
positive, which makes mistakes in sign easier to detect.

### Calculated balances only

Adding up the entries for each request would remove the stored copy. It would become
slower as history grows, and concurrent requests would still need something to lock.
The stored balance serves both purposes.

### Checks in the service only

This would avoid database triggers and keep the logic in Java. A single missed code
path could then store an unbalanced transaction permanently.

## Consequences

**Benefits**

- Every balance can be explained and recalculated.
- Many programming errors become failed commits instead of wrong balances.

**Costs**

- Some rules exist in both Java and SQL and must change together.
- The triggers add queries to every posting.
- Partial refunds and transactions with more than two entries need further design. The
  balance rule already supports several entries, but the posting engine does not.
- The stored balance could differ from the entries if someone changed it by hand. The
  `balance_discrepancies` view detects this but does not prevent it.
