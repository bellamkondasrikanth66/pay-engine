# ADR 014: Synchronous risk assessment

- **Status:** Accepted
- **Date:** 2026-12-30

## Context

A fraud decision is useful only before the money moves, because PayEngine never takes a
transfer back on its own. The payment service must therefore know the decision before it calls
the ledger. The fraud service can be slow or unavailable, and its answer can be lost.

## Decision

The payment service calls the fraud service over HTTP, after the account checks and before the
first ledger request.

- **Fail closed.** Without a usable answer, no transfer is sent. The payment waits in
  `RETRY_SCHEDULED` and uses the existing [recovery](009-ambiguous-outcome-recovery.md).
- **Hold at the end.** After the last attempt, the payment goes to `FRAUD_REVIEW`. It is
  neither rejected nor failed, because nobody has judged it.
- **Ask with the payment's ID.** The fraud service assesses a payment once, so asking again
  after a lost answer is safe.
- **Store the decision with the payment.** A stored approval is not requested again, and the
  database refuses to continue to the ledger without one.
- **Never screen during ledger recovery.** Once a transfer may have been sent, a decision comes
  too late, and the ledger's answer is all that counts.
- Outcomes return to the fraud service as Kafka events. They improve later decisions, but no
  decision waits for them.

## Alternatives considered

### Assessing after the payment, through events

Payments would be faster and would not depend on the fraud service. Suspicious payments would
already be complete, and correcting them would mean reversing transfers.

### Requesting the assessment through events

This would also work before the transfer. Every payment would become asynchronous, and the
client would have to wait for a result that is normally there within milliseconds.

### Allowing payments while the fraud service is down

An outage would switch the protection off, and an attacker could try to cause one.

### Rejecting payments while the fraud service is down

Customers would be refused although nothing is wrong with their payments.

## Consequences

**Benefits**

- No unassessed payment reaches the ledger.
- An outage delays payments and loses none of them.

**Costs**

- New payments depend on one more service. Each needs one more HTTP call.
- If a service accepts connections and does not answer, one attempt can take up to 23 seconds.
- Long outages leave held payments. An operator has to have each of them assessed again, see
  [ADR 017](017-manual-payment-authorization.md).
