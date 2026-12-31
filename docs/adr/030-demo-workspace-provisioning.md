# ADR 030: Preparing demo workspaces

- **Status:** Accepted
- **Date:** 2026-12-31

## Context

A visitor who opens the demo should find customers, balances, payments, a refund, a payment that is held for review,
fraud alerts and notifications. These records are spread over six databases. Preparing them takes several seconds,
and any step can fail or be interrupted.

## Decision

- **The account service manages the workspaces.** Its table `demo_workspaces` says which ones exist and how far each
  one is. It already owns customers and accounts, and it already has a durable worker that opens wallets.
- **All records are created by the normal business logic.** The worker opens accounts, posts deposits in the ledger
  and sends payments through the same APIs that everyone else uses. Nothing is inserted into another database, and
  nothing is backdated. The declined payment really exceeds a balance, and the fraud engine really stops the others.
- **Five stages, each of which can be repeated.** `REGISTRATION`, `ACCOUNTS`, `BALANCES`, `ACTIVITY` and
  `NOTIFICATIONS`. The table stores the current one. All customers and accounts are created in one transaction. Every
  deposit, payment and refund has a fixed idempotency key within its workspace.
- **A lease for each attempt.** If a worker stops, another one continues at the stored stage when the lease ends. An
  attempt that has lost its lease cannot change the table any more.
- **Only a complete workspace is ready.** The worker checks the outcome of every payment and waits for all
  notifications. If this takes longer than two minutes, the workspace fails and the visitor can ask for another one.
- **A launch has a key.** The gateway sends the hash of the key that the browser has chosen. A repeated request
  finds the workspace of the first one, for five minutes. A reset is identified by the workspace that it replaces.

No customer sends more than two of the sample payments, so the fraud rules leave room for the visitor's own ones.

## Alternatives considered

### A prepared pool of workspaces

Visitors would not wait at all. The pool would hold records that perhaps nobody looks at, and the times in it would
be old. Preparing one takes only seconds, and the page shows real progress in the meantime.

### Copying a template with SQL

It is faster, but it would write into the ledger and its history without any of the checks that this project is
about. Every change of a table would also have to be repeated in the template.

### A service of its own

It would have one small table and would need another JVM with some 200 MB of memory.

### A script

`scripts/seed-demo-data.sh` stays as it is, for the development workspace. A process that is started for each visitor
could not continue after an interruption.

## Consequences

- A visitor waits a few seconds. The page shows the stage that is stored in the table.
- The automatic reconciliation of a new workspace starts after two and a half minutes, because the records of the
  last two minutes are too recent to be judged.
- If the payment or the fraud rules change, the expected outcomes in `DemoContent` may have to change as well. The
  preparation then fails visibly instead of showing something wrong.
- The account service now calls five other services, but only its worker does. Creating an account still depends on
  nobody else.
