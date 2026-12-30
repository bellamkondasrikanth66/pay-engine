# Double-entry accounting

Every movement of money in PayEngine is recorded twice: once where it comes from and
once where it goes. The two sides must be equal, so money cannot appear or disappear
unnoticed.

## Accounts

The ledger is written from PayEngine's point of view.

| Account              | Class     | Normal balance | Meaning                                       |
| -------------------- | --------- | -------------- | --------------------------------------------- |
| Customer wallet      | Liability | Credit         | Money that PayEngine owes the customer        |
| `SYSTEM_FUNDING_USD` | Asset     | Debit          | Simulated money received from outside         |

An entry on an account's normal side increases its balance, and an entry on the other
side reduces it:

| Entry  | Customer wallet | `SYSTEM_FUNDING_USD` |
| ------ | --------------- | -------------------- |
| Debit  | Decreases       | Increases            |
| Credit | Increases       | Decreases            |

This can look reversed at first. A customer's money is PayEngine's debt, so
crediting a wallet means owing that customer more.

## The funding account

Deposits need another side, because a wallet cannot simply gain money.
`SYSTEM_FUNDING_USD` stands for the outside world. No real money or bank is involved.
A migration creates this account, and requests can never name it directly.

Its balance always equals the sum of all wallet balances. In accounting terms, assets
equal liabilities.

## Example

| Step                         | Debit                      | Credit                     | A        | B      | Funding   |
| ---------------------------- | -------------------------- | -------------------------- | -------- | ------ | --------- |
| Deposit $1,000 to A          | `SYSTEM_FUNDING_USD` 1,000 | A 1,000                    | $1,000   | $0     | $1,000    |
| Deposit $500 to B            | `SYSTEM_FUNDING_USD` 500   | B 500                      | $1,000   | $500   | $1,500    |
| Transfer $200 from A to B    | A 200                      | B 200                      | $800     | $700   | $1,500    |
| Reverse the transfer         | B 200                      | A 200                      | $1,000   | $500   | $1,500    |

The journal now holds four transactions with eight entries. The transfer is still
there, followed by its correction.

## Journal and balances

- A **journal transaction** is one movement: a deposit, a transfer or a reversal.
- Its two **ledger entries** say which account was debited and which was credited.
- An **account balance** is the running total of an account's entries. It is stored so
  that reading it and checking for sufficient funds do not require adding up the
  account's history.

The journal is the record of what happened. A balance is derived from it and changes
only in the same database transaction as its entries.

## Invariants

These hold after every committed transaction:

1. Each journal transaction has equal debits and credits.
2. Each balance equals the sum of its account's entries.
3. No balance is negative.
4. `SYSTEM_FUNDING_USD` equals the sum of all wallets.
5. Posted transactions and entries never change.
6. Each transaction is reversed at most once, by its exact opposite.

PostgreSQL enforces 1, 3, 5 and 6 itself. The posting engine maintains 2, and 4
follows from the others. The integration tests check them all, including after
concurrent requests and injected failures. See the
[database documentation](../database/ledger-service.md#rules-enforced-by-the-database).

## Money

Amounts are USD with exactly two decimal places. Java code uses `BigDecimal` and
PostgreSQL uses `NUMERIC(19, 2)`. An amount that would need rounding is rejected.
