# Financial transaction flow

This document follows a request through the ledger service and explains what happens
when something fails. The payment service calls these endpoints, as described in
[Payment orchestration](payment-orchestration.md).

## Steps of a posting

Every deposit, transfer and reversal passes through one posting engine:

1. Validate the request.
2. If its idempotency key was already used, return the recorded result.
3. For deposits and transfers, check the accounts with the account service.
4. Open a database transaction.
5. Insert the journal transaction and the idempotency record. Their unique
   constraints claim the reference and the key.
6. Lock both balances, always in ledger account ID order.
7. Check and update the balances.
8. Insert the debit and credit entries.
9. Insert the event that announces the posting.
10. Commit. PostgreSQL checks that the transaction balances and has its event.

The event is sent to Kafka later, from the [outbox](transactional-outbox.md). Kafka is not
involved in the posting.
The account service is called before the database transaction opens, so a slow
response never holds a lock.

## Transfer

```mermaid
sequenceDiagram
    participant C as Calling service
    participant L as ledger-service
    participant A as account-service
    participant DB as ledger_db

    C->>L: Transfer with idempotency key
    L->>DB: Look up reference and key
    DB-->>L: Not used
    L->>A: Get source and destination accounts
    A-->>L: Both ACTIVE
    rect rgba(128, 128, 128, 0.15)
        Note over L,DB: One database transaction
        L->>DB: Insert journal transaction and idempotency record
        L->>DB: Lock both balances in ID order
        L->>L: Check funds
        L->>DB: Update balances, insert debit and credit
        L->>DB: Commit
        DB->>DB: Check that debits equal credits
    end
    DB-->>L: Committed
    L-->>C: 201 Created
```

## Deposit

A deposit follows the same steps with one customer account. The funding account
supplies the other side.

```mermaid
sequenceDiagram
    participant C as Calling service
    participant L as ledger-service
    participant A as account-service
    participant DB as ledger_db

    C->>L: Deposit with idempotency key
    L->>DB: Look up reference and key
    DB-->>L: Not used
    L->>A: Get account
    A-->>L: ACTIVE
    rect rgba(128, 128, 128, 0.15)
        Note over L,DB: One database transaction
        L->>DB: Insert journal transaction and idempotency record
        L->>DB: Lock funding and wallet balances in ID order
        L->>DB: Debit funding, credit wallet
        L->>DB: Commit
    end
    L-->>C: 201 Created
```

## Reversal

```mermaid
sequenceDiagram
    participant C as Calling service
    participant L as ledger-service
    participant DB as ledger_db

    C->>L: Reverse transaction with a new idempotency key
    L->>DB: Look up reference and key
    DB-->>L: Not used
    L->>DB: Read the original and its entries
    rect rgba(128, 128, 128, 0.15)
        Note over L,DB: One database transaction
        L->>DB: Insert reversal, unique per original
        L->>DB: Lock both balances in ID order
        L->>L: Check that the money is still there
        L->>DB: Update balances, insert opposite entries
        L->>DB: Commit
    end
    L-->>C: 201 Created
```

A reversal does not call the account service, and it is allowed for frozen accounts,
because it corrects the ledger instead of starting new activity. If the money was
already spent, the reversal is rejected instead of making the balance negative.

## Lost responses

If the caller receives no answer, it cannot know whether the ledger committed. It
repeats the request with the same key and body:

```mermaid
sequenceDiagram
    participant C as Calling service
    participant L as ledger-service
    participant DB as ledger_db

    C->>L: Transfer, key K
    L->>DB: Commit transfer and record for K
    L--xC: Response lost
    C->>L: Same transfer, key K
    L->>DB: Look up K
    DB-->>L: Recorded result
    L-->>C: 201 Created, Idempotent-Replayed: true
```

If the first request never committed, the repeated one is processed normally. If it
is still running, the repeated one waits for it at step 5. A caller can also
[look up the reference](../api/ledger-service.md#find-it-by-reference), but a missing
reference does not prove that the transfer failed.

## Failure scenarios

| Failure                                       | Result                                                                  |
| --------------------------------------------- | ----------------------------------------------------------------------- |
| Account service is down, slow or unclear      | `503`, nothing posted                                                   |
| Not enough money                              | `422`, everything rolled back, key can be used again                    |
| Error or crash before the commit              | PostgreSQL rolls everything back                                        |
| Crash or lost connection after the commit     | The posting stands, and a retry with the same key returns it            |
| Deadlock or lock timeout                      | Up to three attempts in new transactions, then `503`                    |
| Two identical requests at once                | One posts, the other returns its result                                 |
| Two reversals of one transaction at once      | One posts, the other gets `409`                                         |
| Service bug that writes unbalanced entries    | PostgreSQL rejects the commit                                           |

## Consistency limits

### Account status

The account check and the posting are not one atomic step. The services have separate
databases, so this sequence is possible:

1. The ledger asks for the account, which is `ACTIVE`.
2. Someone freezes the account.
3. The ledger commits the transfer.

The transfer was allowed by the status the ledger saw, but it commits shortly after
the freeze. The delay is normally short, but it is not strictly bounded. The ledger
itself stays correct: this affects whether a transfer should have been allowed, not
whether it balances.

A distributed lock would couple the availability of both services for little benefit.
A better mitigation, if stricter freezes are needed, is for the ledger to keep its own
hold on an account, set by the account service and read under the same lock as the
balance. A freeze would then take effect in a definite order with the postings.

### Other limits

- Balances read through the API are correct when they are read and may change
  immediately afterwards. Only the check inside a posting is decisive.
- A ledger posting is atomic only within the ledger. Coordinating it with a payment's
  state is the payment service's task. See [Payment recovery](payment-recovery.md).
- The ledger cannot accept deposits or transfers while the account service is down.
