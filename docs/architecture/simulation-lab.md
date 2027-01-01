# Simulation Lab

Ten short scenarios show how PayEngine handles the situations that make payments difficult: repeated requests,
simultaneous payments, fraud, lost answers, outages and refunds. A visitor starts one with a click and then sees what
each service has done, with the balances before and after.

The same services that process every other payment produce the results, and a run only passes if their records prove it.
A diagram shows what happened, and every state in it comes from these records. [ADR 033](../adr/033-simulation-lab.md) and
[ADR 034](../adr/034-controlled-failures.md) contain the decisions, and the [API guide](../api/simulations.md) the
endpoints.

![The Simulation Lab](../frontend/images/simulation-light.png)

## Run a scenario

1. [Start all services and the frontend](../../README.md#getting-started) and open <http://localhost:5173>.
2. Choose **Launch Interactive Demo** and wait until the sandbox is ready.
3. Open **Simulation Lab** in the navigation.
4. Choose **Run Simulation** on a card, read what will happen, and confirm with **Run now**.
5. Follow the diagram. A reload or the back button never starts a run again.
6. Look at the run again with the [visual replay](#the-visual-replay), or open the other two tabs.

**View scenario** on a card shows a scenario without running it.

Scenarios have fixed accounts and amounts. A visitor chooses only which one to run.

## Scenarios

| Scenario                   | What happens                                                    | Expected financial result                            | Concept                                       | Typical duration |
| -------------------------- | --------------------------------------------------------------- | ---------------------------------------------------- | --------------------------------------------- | ---------------: |
| Duplicate Payment          | Five identical requests for $100 at once, with the same key      | One transfer. $500 becomes $400                      | [Durable idempotency](../adr/008-payment-idempotency.md) | 0.7 s |
| Concurrent Payments        | Five different payments of $100 at once, from $250               | Two transfers, three rejections, $50 left            | [Row-level locking](../adr/005-financial-concurrency-control.md) | 1.2 s |
| Insufficient Balance       | $500 from an account with $100                                   | Nothing moves. The ledger refuses                    | [Validation in the ledger](financial-transaction-flow.md) | 0.6 s |
| High-Value Payment Review  | $6,000 from an account with $8,000                               | Nothing moves. The payment is held for an operator   | [Risk-based screening](fraud-detection-engine.md) | 0.7 s |
| Fraudulent Payment Detection | $10,000 from an account with $12,000                           | Nothing moves. The ledger is never asked             | [Fraud rules before the transfer](risk-scoring.md) | 0.6 s |
| Lost Payment Response      | The ledger posts $100, and its answer is discarded               | One transfer, found again by its reference           | [Ambiguous outcomes](payment-recovery.md)     | 5.3 s            |
| Service Outage Recovery    | The first attempt ends as if the ledger were down                | One transfer, by the stored retry                    | [Retry with backoff](payment-recovery.md)     | 5.3 s            |
| Delayed Notification       | The event about the payment is published five seconds later      | One transfer at once, two notifications later        | [Transactional outbox](transactional-outbox.md) | 6.5 s          |
| Payment Reversal and Refund | $200 are paid and refunded, and the refund is repeated          | A transfer and one reversal. Both balances are back  | [Compensating entries](double-entry-accounting.md) | 1.0 s |
| Financial Integrity Check  | Payments and the ledger of the visitor are compared one by one   | Only reads. Everything agrees                        | [Independent reconciliation](financial-reconciliation.md) | 0.7 s |

The durations are typical values of single runs in the [isolated environment](#measurements). The first run of a
visitor takes longer, because the lab is created then.

## Live, controlled and recorded

| Label                      | Scenarios                                                     | What is real                                                        |
| -------------------------- | ------------------------------------------------------------- | ------------------------------------------------------------------- |
| **Live transaction**       | The seven others                                              | Everything                                                          |
| **Controlled failure**     | Lost Payment Response, Service Outage Recovery, Delayed Notification | The payment, the recovery and the evidence. One failure of this one payment is simulated inside the payment service |
| **Recorded demonstration** | An addition to these three, behind **View recording**         | A run from the past, in an isolated environment with all services. Nothing happens now |

A recording is a file in the
[repository](../../services/account-service/src/main/resources/simulation-recordings). It names the version, the commit
and the day, and has no run ID. The service does not start with a file that claims to be something else, and a test
compares each recording with what its scenario does today. So a changed scenario needs a new recording.

With `SIMULATION_CONTROLLED_FAILURES=false`, the three scenarios cannot be started and only show their recording.

![A recorded demonstration](../frontend/images/simulation-recording.png)

## The result page

| Part                  | Shows                                                                                          |
| --------------------- | ---------------------------------------------------------------------------------------------- |
| Result                | What happened in one sentence, and five key figures of the scenario                            |
| **Overview**          | The transaction flow, the balances before and after, the checks in short, and what to learn from it |
| **Execution Details** | The timeline with the time and origin of every event, each check with its expected and actual value, and the references of payments and ledger transactions |
| **How It Works**      | The business problem, how PayEngine handles it, what would go wrong without that, and links to the documents |

A value that nobody could read is called "Unavailable" and never shown as zero. The address remembers the run and the
tab.

Before the first run, the same page says "Not executed yet". It shows the accounts, the amounts and the expected
outcome, and the diagram is a concept without states.

![The preview of a scenario](../frontend/images/simulation-preview.png)

### What a picture of a run means

The page shows four different things, and says which one it is:

| Kind                       | Where it appears                          | Where the states come from                                    |
| -------------------------- | ----------------------------------------- | ------------------------------------------------------------- |
| **Live execution**         | While a run is in progress                | The steps that the services have recorded so far              |
| **Visual replay**          | After a run, under "Visual replay"        | The same steps once more, slowed down in the browser          |
| **Concept**                | "Expected flow" before a run, and tiles with a dashed border | The explanation of the scenario, not an event |
| **Recorded demonstration** | Behind **View recording**                 | The steps of a run in the past                                |

![A run in progress](../frontend/images/simulation-live.png)

Two things happen without an event of their own: the lock on the ledger account in Concurrent Payments, and the lookup
of the stored reference in Lost Payment Response. Their tiles have a dashed border, and a note says what is known. So
the page does not claim which of five payments got the lock first.

### The diagrams

| Scenario                     | The diagram shows                                                                     |
| ---------------------------- | ------------------------------------------------------------------------------------- |
| [Duplicate Payment](../frontend/images/simulation-duplicate-payment.png) | Five requests meet at one key. One creates the payment, four get it as their answer |
| [Concurrent Payments](../frontend/images/simulation-concurrent-payments.png) | Five payments wait for one account, and then separate into completed and rejected |
| [Insufficient Balance](../frontend/images/simulation-insufficient-balance.png) | The path ends at the ledger. Bars compare the balance with the amount |
| [High-Value Payment Review](../frontend/images/simulation-high-value-payment.png) | The path stops at a person, in front of the ledger |
| [Fraudulent Payment Detection](../frontend/images/simulation-fraudulent-payment.png) | The path leads to a refusal. The way to the ledger stays unused |
| [Lost Payment Response](../frontend/images/simulation-lost-response.png) | The answer breaks off, and recovery finds the transfer on a second path |
| [Service Outage Recovery](../frontend/images/simulation-service-outage.png) | A failed first attempt, and the detour through the stored retry |
| [Delayed Notification](../frontend/images/simulation-delayed-notification.png) | The payment and the message about it on two separate paths |
| [Payment Reversal and Refund](../frontend/images/simulation-payment-refund.png) | The transfer there, and the compensating entry back |
| [Financial Integrity Check](../frontend/images/simulation-financial-integrity.png) | Four kinds of records meet in one comparison, for the workspace and for the simulations |

![Five concurrent payments](../frontend/images/simulation-concurrent-payments.png)

On a narrow screen, the diagrams run [from top to bottom](../frontend/images/simulation-mobile.png).

### The visual replay

Most runs are over in about a second. The replay shows their recorded steps one after the other, with 1.5 seconds for
each, or with half or twice that speed. It can be paused and moved step by step.

- It changes only what the browser draws. It **sends no request**, so it cannot make a payment, start a run or use up a
  limit. A [browser test](../frontend/testing.md#tests-with-real-services) proves that with real payments.
- It always has the order of the recorded steps, and the real duration stands beside it.
- Key figures, balances and checks stay as they are, because they belong to the result and not to the replay.
- With reduced motion in the system settings, the states change without movement.

![The replay after four of seven steps](../frontend/images/simulation-replay.png)

## How a run works

```mermaid
sequenceDiagram
    participant P as Page
    participant GW as api-gateway
    participant A as account-service
    participant W as Worker in account-service
    participant S as Payment, ledger and other services

    P->>GW: Start, with a new idempotency key
    GW->>A: Start, in the workspace of the session
    A->>A: Limits left? Store the run
    A-->>P: 202 with the run
    W->>A: Claim the run with a lease
    W->>S: First run only: register the lab
    W->>S: Reserve payments of the visitor's allowance
    W->>A: Open two accounts in the lab
    W->>S: Deposit virtual money, read balances
    W->>S: The requests of the scenario, with keys made from the run ID
    loop Until the result is known
        W->>S: Read payments, entries, events, alerts
    end
    W->>A: Compare with the expectations, store the result
    loop About once a second
        P->>GW: Read the run
        GW-->>P: Steps, balances, result
    end
```

```mermaid
stateDiagram-v2
    [*] --> CREATED: Start
    CREATED --> PREPARING: A worker takes it
    PREPARING --> RUNNING: Accounts and money are ready
    RUNNING --> VERIFYING: The scenario is over
    RUNNING --> PENDING_RECOVERY: No result after 3 seconds
    PENDING_RECOVERY --> RUNNING: Something has changed
    VERIFYING --> PASSED: Every expectation confirmed
    VERIFYING --> FAILED: One contradicted
    VERIFYING --> INCONCLUSIVE: Something not verifiable
    PENDING_RECOVERY --> INCONCLUSIVE: Workspace ended, or 10 minutes
    PASSED --> [*]
    FAILED --> [*]
    INCONCLUSIVE --> [*]
```

**Evidence decides.** Each scenario lists what it expects. A worker compares that with the balances and entries of the
ledger, the payments and their histories, fraud alerts, events and notifications. An HTTP status alone never proves
anything about money. A payment that is refused can therefore be a success, if it had to be refused.

**The timeline** contains only steps that a service has recorded, with the time of that service. Services on different
computers could have slightly different clocks.

![The timeline, the checks and the references of a lost answer](../frontend/images/simulation-details.png)

## Isolation

```mermaid
flowchart LR
    V["Visitor"] -->|"session"| GW["api-gateway"]
    GW --> RUN
    subgraph own["Workspace of the visitor"]
        RUN["Runs, steps, results"]
        OWN["Customers, accounts, payments<br/>of the dashboard"]
    end
    subgraph lab["Lab: a second workspace"]
        LAB["Simulation accounts, payments,<br/>entries, alerts, notifications"]
    end
    W["Worker in account-service"] -->|"writes results"| RUN
    W -->|"uses the APIs"| LAB
    W -->|"integrity check: only reads"| OWN
    GW -.->|"cannot name it"| lab
```

- Simulated payments are in a **workspace of their own**, the lab. They change no balance, chart, notification or fraud
  statistic of the visitor. [Row-level security](demo-workspaces.md#isolation) separates the lab like any other
  workspace.
- Every run opens **two new accounts**, so no earlier run influences it.
- No session can name a lab. The result page therefore shows references of the simulated payments, but the payment and
  ledger pages cannot open them.
- A failure belongs to **one payment**. No service, queue or connection is stopped or slowed down for others.
- The lab is removed together with the workspace of the visitor.
- The development workspace cannot run simulations. The service and a constraint in the database refuse it.

## Limits

| Limit                                            | Default | Setting                  | When it is reached                     |
| ------------------------------------------------ | ------: | ------------------------ | -------------------------------------- |
| Unfinished runs of a visitor                     | 1       |                          | `409 SIMULATION_RUNNING`               |
| Runs at the same time, for all visitors          | 5       | `SIMULATION_MAX_RUNNING` | `503 SIMULATION_CAPACITY_REACHED`      |
| Runs of a visitor                                | 20      | `SIMULATION_MAX_RUNS`    | `409 DEMO_LIMIT_REACHED`               |
| Payments of a visitor, **including** simulations | 100     | `DEMO_MAX_PAYMENTS`      | `409 DEMO_LIMIT_REACHED`               |
| Payments of one run                              | 5       |                          | A scenario cannot define more          |
| Starts at the gateway                            | 10 a minute, 3 at once | [Rate limits](../api/api-gateway.md#rate-limits) | `429 RATE_LIMIT_EXCEEDED` |
| Time until a run ends without proof              | 10 min  | `SIMULATION_TIMEOUT`     | The run is inconclusive                |

A run that waits for recovery does not count as running, so a slow payment of one visitor does not keep the others from
starting theirs. Limits are counted in the database, in the transaction that creates the run. A restart or simultaneous
requests do not get around them. A reset gives a visitor a new workspace with new limits, but resets are limited
[as well](../adr/032-demo-limits.md).

`SIMULATIONS_ENABLED=false` switches the lab off. `SIMULATION_POLL_INTERVAL` (`500ms`) is how often a worker looks for
a new run.

## When something goes wrong

| Event                                         | What happens                                                                                   |
| --------------------------------------------- | ---------------------------------------------------------------------------------------------- |
| The page is reloaded or closed                | The run continues. The address of the page names it                                            |
| The button is clicked twice                   | Both requests have the same key, so there is one run                                           |
| The account service stops                     | Another worker continues after the lease of 45 seconds. It reads stored outcomes and repeats interrupted requests with the same keys |
| The payment or ledger service stops           | The run waits. It claims nothing, and continues when the service is back                        |
| Redis stops                                   | The page gets no answer. The run finishes in the background                                    |
| The visitor resets or leaves                  | The run ends as inconclusive. Its payment still reaches its outcome, and the new workspace starts without runs |
| No proof after 10 minutes                     | The run ends as inconclusive, and never as passed                                              |

The lab never repeats a payment to get over a problem. Recovery is the work of the
[payment service](payment-recovery.md), which does not know that it is a demonstration.

![A payment after its recovery](../frontend/images/simulation-lost-response.png)

## Verification

All scenarios and failures were tried with the real services in an isolated environment on December 31, 2026.

| Check                                                      | Expected                                        | Actual                                                    |
| ---------------------------------------------------------- | ----------------------------------------------- | --------------------------------------------------------- |
| Ten scenarios                                              | All pass                                        | All passed, every expectation confirmed                   |
| Dashboard of the visitor afterwards                        | Unchanged                                       | Unchanged                                                 |
| Independent queries after 46 runs of 21 visitors           | Debits equal credits, one transfer for each completed payment, no negative balance | 46 completed payments with 46 transfers, 6 refunds with 6 reversals, no difference |
| Two visitors at the same time                              | Neither sees or changes anything of the other   | `404` for each other's runs, other records unchanged      |
| Three starts with the same key at once                     | One run                                         | One run                                                   |
| Reset and exit during a run                                | Money in a safe state, nothing in the new workspace | One deposit and one transfer each, no runs there      |
| Account service killed during three runs                   | No second payment                               | None. The runs passed after 46 to 58 seconds              |
| Payment service killed during a recovery                   | One transfer                                    | One transfer. The run passed after 9.6 seconds            |
| Ledger service killed during Duplicate Payment             | No success before it returns                    | Waited, then passed after 13.6 seconds with one transfer  |
| Run 21, and a run that needs more payments than are left   | Refused with a reason                           | `409 DEMO_LIMIT_REACHED`                                  |
| Removal of an idle workspace                               | It and its lab disappear from all databases     | No row left. An active visitor and the development workspace were not affected |

The [integration tests](../../services/account-service/src/test/java/com/payengine/account/simulation) cover the same
rules with stand-ins for the other services, and [browser tests](../frontend/testing.md#tests-with-real-services) repeat
the most important ones with real services.

### Measurements

On a computer with 8 GB, an ARM processor and all services. This was light use and **not a load test**.

| Measured                                  | No simulation | One at a time | Five visitors at once |
| ----------------------------------------- | ------------: | ------------: | --------------------: |
| All Java processes                        | 1,942 MB      | 1,955 MB      | 1,975 MB              |
| PostgreSQL                                | 188 MB        | 202 MB        | 254 MB                |
| Database connections, at most             | 24            | 27            | 39                    |
| Reads of another visitor, median          | 31 ms         | 26 ms         | 59 ms                 |
| Reads of another visitor, slowest 5 percent | 81 ms       | 143 ms        | 282 ms                |
| Payments of another visitor, median       | 228 ms        | 176 ms        | 552 ms                |

- A run adds about 110 KB to the databases, until its workspace is removed.
- With five visitors at once, a run takes longer: Concurrent Payments took up to 3.4 seconds and Delayed Notification
  up to 9.5 seconds. All 15 runs passed.
- **The slower payments of the last column did not appear again** in two longer tests with 179 simulations. See
  [Benchmark results](../performance/benchmark-results.md#slower-payments-during-simulations).
- Kafka and Redis needed 634 MB and 16 MB. [Running on a small server](small-server.md) has the numbers without
  simulations.

## Known limitations

- The failures are simulated inside the payment service. They show its reaction, but not every kind of broken network.
  Integration tests do that with real interrupted connections.
- A visitor cannot approve the held payment, because operator functions do not exist in the demo.
- After a crash of the account service, a run waits for its lease, so it can take almost a minute longer.
- If Redis restarts, all sessions end. Running simulations finish, but nobody can open them any more.
- Progress is read about once a second. There is no live connection, so the diagram of a short run often goes straight to
  its end. The replay shows what was in between.
- A diagram can only be as detailed as the records. Two steps of different services within a few milliseconds may be
  drawn in the wrong order, because every service has its own clock.
- Only one language and only USD exist.

## Add a scenario

Implement [`Simulation`](../../services/account-service/src/main/java/com/payengine/account/simulation/Simulation.java):
a definition and a method that uses `Execution` to act and to compare. Every action needs a name of its own, because a
worker that continues a run recognizes finished actions by it. The explanation for the page belongs to
[`scenarios.ts`](../../frontend/src/features/simulations/scenarios.ts), and its diagram to
[`flow/scenarios`](../../frontend/src/features/simulations/flow/scenarios). The
[frontend architecture](../frontend/frontend-architecture.md#simulations) says how a diagram is described.
