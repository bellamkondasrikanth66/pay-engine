# Financial verification

A test with quick answers is worth nothing if money is wrong afterwards. `performance/finances.py` proves from the
databases of the isolated environment that it is not. It only reads.

```bash
./performance/finances.py
```

## Waiting first

A check in the middle of the work would prove nothing. So it first waits until there is no

- payment or refund without a final status
- event that was not published
- simulation without a result
- record that the reconciliation service has not verified yet, which takes two minutes by design

If something is still open after 5 minutes, the result says **INCOMPLETE** and the command fails. An incomplete check is
never called correct.

## What is checked

Every line counts violations, so the only good value is 0.

| Requirement                                   | Check                                                                                   |
| --------------------------------------------- | --------------------------------------------------------------------------------------- |
| Debits equal credits                          | For each transaction, and for all entries together                                      |
| No negative balance                           | Every balance                                                                           |
| Wallets match the journal                     | Each balance equals the sum of its entries                                              |
| Funding equals wallets                        | In each workspace, the simulated money that was paid in equals what the wallets contain |
| Completed payments match transfers            | The same reference, transaction, workspace, amount and accounts on both sides           |
| Completed refunds match reversals             | The same, and the reversal names the original transfer                                  |
| Held and refused payments moved nothing       | No transfer exists for a payment that is not completed                                  |
| No transfer or reversal without its cause     | Every transaction in the ledger belongs to a payment or refund                          |
| Repetitions had no effect                     | Every payment belongs to exactly one request key, and no transfer was reversed twice     |
| Workspaces stay separate                      | Entries, transactions and accounts are in the same workspace                            |

Payments are in one database and transfers in another. The script reads both completely and compares them, and does not
rely on what one service says about the other.

The reconciliation service does a similar check by itself. Its open findings and the results of its runs are part of the
report, as a second opinion. An open finding makes the command fail as well.

## Checks during the tests

Some things are only visible at the moment when they happen. The k6 tests themselves check that

- a payment changes both balances by exactly its amount
- the same request sent 8 times at once is one payment, and debits the account once
- the same key with other contents is refused
- an account never pays more than it has, even for four payments at once
- the same key in two workspaces means two different payments
- a visitor gets `404` for the payments, accounts and entries of another one

## Results

The results for each test are in [Benchmark results](benchmark-results.md#financial-integrity).
