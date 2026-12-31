# Manual review

Two kinds of payments wait for a person. This document explains what an operator can do about
them, and what deliberately nobody can do.

| Status          | What is known                         | What an operator can do                       |
| --------------- | ------------------------------------- | --------------------------------------------- |
| `FRAUD_REVIEW`  | Nothing was sent, no money moved      | Approve, reject or repeat the assessment      |
| `MANUAL_REVIEW` | The ledger's answer is missing or contradicts the payment | Ask the ledger again      |

The [API guide](../api/operator-review.md) shows the requests.

## Held payments

```mermaid
stateDiagram-v2
    FRAUD_REVIEW --> VALIDATING: Approve, if assessed as REVIEW
    FRAUD_REVIEW --> VALIDATING: Repeat assessment, if there is none
    FRAUD_REVIEW --> REJECTED: Reject
    VALIDATING --> PROCESSING: Accounts active, approval valid
    VALIDATING --> REJECTED: Account frozen or missing
    VALIDATING --> FRAUD_REVIEW: Approval expired
    PROCESSING --> COMPLETED: Ledger confirmed
    PROCESSING --> REJECTED: Ledger refused
```

### Approving

An approval does not complete a payment. It gives the payment back to the
[normal workflow](payment-orchestration.md), which checks the accounts, asks the ledger and
handles every failure as usual.

```mermaid
sequenceDiagram
    actor O as Operator
    participant P as payment-service
    participant DB as payment_db
    participant A as account-service
    participant L as ledger-service

    O->>P: Approve with action ID and reason
    P->>DB: Lock payment. Store action, approval and VALIDATING together
    P->>A: Are both accounts still active?
    A-->>P: ACTIVE
    P->>DB: PROCESSING, only if the approval is still valid
    P->>L: Transfer with the original reference
    L-->>P: Transaction
    P->>DB: COMPLETED
    P-->>O: Recorded action and the payment's current state
```

- **The fraud decision stays what it was.** The assessment remains `REVIEW`, with its score and
  rules. The approval is a second, separate record.
- **It fits one payment only.** The approval repeats the payment's assessment, accounts, amount,
  currency and ledger reference. A foreign key over all of them connects the two, so it cannot
  be used for another payment or for changed details.
- **It expires** after 15 minutes (`PAYMENT_APPROVAL_VALIDITY`). If the transfer could not be
  sent by then, for example because the account service was down, the payment is held again
  and needs a new approval.
- **`BLOCK` cannot be approved.** Neither the code nor the constraint
  `ck_payment_approvals_decision` allows it.
- **Unassessed payments cannot be approved** either. The operator first has the
  assessment repeated. The payment then follows its result: it continues, is held or is declined.

### Rejecting

A held payment was never sent to the ledger, which
`ck_payments_held_before_ledger` guarantees. Rejecting it is therefore certain to have no
financial effect. The payer is told that the payment was declined, but not why.

### Two operators at once

Every action locks the payment's row and then looks at its status. The first one changes it, and
all others get `409 REVIEW_NOT_PENDING`. A payment can therefore not be approved and rejected,
or approved twice. The transfer always has the payment's original ledger reference, so even a
repeated request could post it only once.

## Unknown outcomes

A payment in `MANUAL_REVIEW` may or may not have moved money. The only action is to ask
the ledger again:

| The ledger's answer        | Recorded as   | Effect                                                    |
| -------------------------- | ------------- | --------------------------------------------------------- |
| Exactly the expected transaction | `CONFIRMED` | The payment is completed with it. Nothing is posted   |
| A different transaction    | `MISMATCH`    | Stays in `MANUAL_REVIEW`                                  |
| No transaction             | `NOT_FOUND`   | Stays in `MANUAL_REVIEW`                                  |
| No answer                  | `UNAVAILABLE` | Stays in `MANUAL_REVIEW`                                  |

`NOT_FOUND` settles nothing, because an earlier request
[could still commit](payment-recovery.md#not-found-is-not-failed). Refunds work in the same way
with their reversal.

There is **no** button that forces a payment to be completed or failed, changes a balance or
reverses a transfer. A payment that never gets evidence stays in `MANUAL_REVIEW`. That is
unsatisfying, but it is the truth.

[Reconciliation](financial-reconciliation.md) looks from the other side. If the transfer of such a
payment appears later, it reports `PENDING_PAYMENT_WITH_POSTING`, and a recheck here
settles both.

## Audit

`operator_actions` keeps every action with its operator, reason, time, status before and
after, the fraud decision at that time and the ledger's answer. Refused actions are kept as well.
The table accepts no `UPDATE`, `DELETE` or `TRUNCATE`.

It works in both directions: a deferred trigger refuses to commit a payment that left
`FRAUD_REVIEW` or `MANUAL_REVIEW` without a matching action.

Every action has an ID that the operator's client chooses. Repeating a request with the same ID
returns the recorded result and does nothing. The same ID with other content is refused.

## Operator protection

These functions decide about money, so they need more than the rest of the local system:

| Protection         | Behaviour                                                                       |
| ------------------ | ------------------------------------------------------------------------------- |
| Off by default     | Without `OPERATOR_MODE_ENABLED=true`, every request gets `403`                  |
| Credentials        | HTTP Basic with a name and a random password from `.env`. A missing, short or default password stops the service at startup |
| This computer only | Requests from another address or through a proxy get `403`. The [gateway](../adr/021-centralized-api-gateway.md) marks its requests and does not know these functions |
| Identity           | The name in the audit comes from the verified credentials. Headers such as `X-Operator` have no effect |
| Traces             | Denied access is logged and counted, without the credentials                    |

**This protects a demonstration on one computer.** There is one shared login, no roles and no
second pair of eyes. A real system needs individual accounts, roles, transport encryption and
approval by two people for large amounts.

The payment and reconciliation services share the code in
[`libs/operator-access`](../../libs/operator-access).

## What customers learn

| Event                     | Message to the payer                                                              |
| ------------------------- | --------------------------------------------------------------------------------- |
| `PAYMENT_REVIEW_APPROVED` | It passed the review and will be processed. This does not confirm its completion  |
| `PAYMENT_REVIEW_REJECTED` | It was declined and no money was moved                                            |

`PAYMENT_COMPLETED` follows only after the ledger has confirmed the transfer. The recipient hears
about the payment only then.

`PAYMENT_REJECTED` is also published for a rejected review, because other consumers rely on it
as the end of a payment. The notification service creates only one message for the two.
