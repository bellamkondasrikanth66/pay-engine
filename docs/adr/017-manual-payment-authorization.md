# ADR 017: Manual payment authorization

- **Status:** Accepted
- **Date:** 2026-12-30

## Context

The fraud service holds payments for review, and until now nobody could release them. A release
moves money, so it must not become a way around the
[fraud screening](014-synchronous-risk-assessment.md) or the rule that the ledger decides about every
transfer. There is also no authentication in the system yet.

Payments with an unknown outcome wait for a person as well. For them, a wrong decision could charge
a customer twice.

## Decision

**An approval is a separate record that opens the normal workflow once.**

- The fraud decision stays `REVIEW`. The approval is stored in `payment_approvals`, together with
  the assessment, accounts, amount, currency and ledger reference that it is about.
- A foreign key over all these columns connects it to the payment, so it fits nothing else.
- The rule that no payment is sent without permission becomes "`ALLOW`, or `REVIEW` with a valid
  approval". `BLOCK` can never be approved.
- An approval expires after 15 minutes. The accounts and the balance are checked as for any payment.
- The payment's row lock lets only one of several simultaneous decisions succeed.

**An unknown outcome is settled by evidence only.** An operator can have the ledger asked again. If it
has exactly the expected transaction, the payment is completed with it. Nothing else changes the
payment, and nothing forces it.

**Operator functions are protected separately.** They are off by default, need a random
password from the local configuration and accept only direct requests from the same computer. The
operator's name comes from the credentials.

**Every action is recorded,** also refused ones. The database does not commit a payment that left a
review without its action.

## Alternatives considered

### Changing the assessment to `ALLOW`

The workflow would need no change. But the history would then claim that the rules had allowed the
payment.

### Calling the ledger directly from the review

It would be one step less. But recovery, idempotency and the account checks would have to exist
twice.

### A button to complete or fail a payment

It would empty the list. If the operator is wrong, a customer pays twice or not at all, and the
payment contradicts the ledger.

### Full authentication now

Accounts and roles belong at the gateway and concern all services. Until then, protection that is
small and honest about its limits is better than an open endpoint.

## Consequences

**Benefits**

- An approved payment behaves like every other payment, also in failures.
- The database enforces the scope of an approval, whatever the code does.
- It stays visible what the rules said and what a person decided.

**Costs**

- An approval can expire during a long outage and must then be given again.
- Payments without evidence stay in `MANUAL_REVIEW` without a time limit.
- All operators share one login. Individual accounts, roles and approval by two people are missing.
