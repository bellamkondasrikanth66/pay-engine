# ADR 025: Automatic wallets for new accounts

- **Status:** Accepted
- **Date:** 2026-12-31

## Context

A customer's account belongs to the account service, and its wallet to the ledger service. Until now, somebody
had to open the wallet through the ledger's internal API. An account that was created in the frontend could
neither pay nor receive money, and no page could change that.

Clients must never reach the internal API of the ledger, and the two services cannot share a transaction.

## Decision

- **The account service asks for the wallet.** It uses the existing endpoint of the ledger,
  `POST /internal/v1/ledger/accounts`. The ledger stays the only owner of wallets.
- **The request is stored with the account.** A row in `wallet_requests` is written in the transaction that
  creates the account, so no account can be forgotten after a crash.
- **It happens afterwards.** A worker calls the ledger a moment later and outside any transaction. An account can
  be created while the ledger service is down.
- **Retry without a limit.** After a failure, the worker waits 2 seconds, then twice as long each time, up to 5
  minutes. Up to half of each delay is random. Repeating is safe, because the ledger answers with the
  wallet that exists.
- **Several instances can run.** Each request is claimed with a lease of 30 seconds and `SKIP LOCKED`. The result
  of an attempt that came too late cannot postpone a newer one.
- **No money.** The wallet is empty. Deposits remain a separate, deliberate step for the operator of the system.
- **Older accounts are left alone.** The migration requests nothing for them.

## Alternatives considered

### Call the ledger while the account is created

The user would get the wallet at once. But if the answer were lost, the account service could neither confirm nor
undo it, and nobody could create an account during an outage of the ledger.

### Let the browser or the gateway open it

This would make an internal endpoint of the ledger reachable for clients. A closed tab would also leave an account
without a wallet.

### An event through Kafka

It fits the other events of the system. The account service would need an outbox and topics, and the ledger its
first consumer, for one call that is already idempotent. Wallets would also wait for Kafka, which is optional
for payments today.

### Open the wallet with the first deposit or payment

A misspelled account ID would silently create a wallet, and a deposit would no longer prove that the account was
known before.

## Consequences

**Benefits**

- A new account can receive payments about a second later, without any manual step.
- An outage delays wallets and loses none.

**Costs**

- The account and ledger services now call each other. Neither needs the other to start. The account service only
  calls from its worker, so no request can wait in a circle.
- For a moment, an account exists without a wallet. The frontend says that it is being opened.
- The account service has a background worker and a table that is not about accounts.
