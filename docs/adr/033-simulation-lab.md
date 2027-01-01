# ADR 033: Simulation Lab

- **Status:** Accepted
- **Date:** 2026-12-31

## Context

A visitor of the demo should be able to watch how PayEngine handles duplicate requests, concurrent payments, fraud,
failures and refunds. The results have to be real: made by the services that handle every other payment, and verified
with their records. At the same time, a demonstration must not change the visitor's own balances, statistics or fraud
history, and ten visitors share one small server.

## Decision

### A module of the account service

The package `simulation` of the account service runs the scenarios. This service already manages the visitors'
workspaces, has a client for every other service, and has workers that survive a restart. A service of its own would
need another 200 MB of memory for two small tables.

The module only uses the APIs of the other services. It cannot write into their databases, and it decides nothing
about money.

### A second workspace for the demonstrations

The first simulation of a visitor creates a **lab**: a workspace that belongs to the visitor's own one and holds the
simulation accounts, payments, ledger entries and notifications. Row-level security separates it like every other
workspace. So a demonstration can neither appear in the visitor's dashboard nor count in the visitor's fraud rules,
without any filter that somebody could forget.

The lab is retired and removed together with the visitor's workspace. Every run opens two new accounts in it, so that
earlier runs do not influence its balances or its fraud history.

The run itself, its steps and its result belong to the visitor's workspace. They contain what the pages need to show,
because the lab cannot be opened like a normal workspace.

### Runs that can be continued

`simulation_runs` is a queue with leases, like the other workers' tables. An action of a scenario that changes
something has a name and is stored in `simulation_steps` with its outcome. If a worker stops, another one continues:
it reads the stored outcomes instead of repeating the actions. An action that was interrupted before it was stored is
sent again with the same idempotency key, which is derived from the run.

```
CREATED --> PREPARING --> RUNNING --> VERIFYING --> PASSED | FAILED | INCONCLUSIVE
                            |  ^
                            v  |
                       PENDING_RECOVERY
```

- A run waits a few seconds for a result. After that, it becomes `PENDING_RECOVERY` and gives its worker back.
- Every unfinished state can also end as `INCONCLUSIVE`.
- No transaction is open during a call to another service.
- After ten minutes without proof, the run is `INCONCLUSIVE`. So is one whose visitor has left. What happens to its
  payment is decided by the payment service alone.

### Evidence decides the result

Each scenario defines its expectations. Each of them is compared with what the services have stored: balances and
entries of the ledger, payments and their history, fraud alerts, events and notifications. An HTTP status alone never
proves a financial result. The timeline contains only steps with such evidence, and their original times.

- **Passed:** every expectation was confirmed. That can include a payment that was refused, if it had to be.
- **Failed:** at least one expectation was contradicted.
- **Inconclusive:** nothing was contradicted, but something could not be verified.

### Limits

| Limit                                      | Default | Where it is enforced                                  |
| ------------------------------------------ | ------- | ----------------------------------------------------- |
| Unfinished simulations of a workspace      | 1       | Unique index                                          |
| Simulations that run at the same time      | 5       | Transaction with a lock, and the number of workers    |
| Simulations of a workspace                 | 20      | Counter in the transaction that creates the run       |
| Payments of one scenario                   | 5       | Definition of the scenario, constraint                |
| Payments of a visitor, including these     | 100     | Payment service, where a run reserves what it needs   |

The development workspace cannot run simulations.

## Alternatives considered

### Accounts in the visitor's own workspace

The records could be opened in the normal pages. But every total, chart, list, fraud rule and limit would have to leave
them out or explain them, in five services.

### The payment service as host

Most scenarios are about payments, but the service that is demonstrated would then also judge itself. It has no client
for notifications or reconciliation, and it does not know the visitors' workspaces.

### Recorded demonstrations only

They are safe and cheap. But a recording does not show that the system works now, and seven of the ten scenarios need
nothing that a visitor could not do by hand.

### Server-sent events for the progress

A simulation takes a few seconds, and its steps are in the database. Asking once a second needs no open connection
through the gateway and continues by itself after a restart.

## Consequences

- The visitor cannot open a simulated payment in the payment page. The result page shows its references instead.
- A visitor who uses the lab needs a second workspace in every service. It is created only when it is needed.
- The automatic reconciliation also examines each lab, so an error in a simulated payment would be found there, too.
- A simulation uses up to five of the visitor's 100 payments.
