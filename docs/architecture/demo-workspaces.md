# Demo workspaces

Anonymous visitors can use the real application with virtual money. Each of them gets a temporary workspace with its
own customers, accounts, payments, ledger, fraud alerts, notifications and reconciliation. This document describes
the whole of it. The decisions behind it are in these records:

| Topic                                 | Decision record                                                    |
| ------------------------------------- | ------------------------------------------------------------------ |
| Separation of the records             | [ADR 026](../adr/026-shared-services-with-separate-workspaces.md)  |
| Trust between the services            | [ADR 027](../adr/027-authenticated-service-calls.md)               |
| Workspaces in events                  | [ADR 028](../adr/028-workspaces-in-events.md)                      |
| Sessions                              | [ADR 029](../adr/029-anonymous-visitor-sessions.md)                |
| Preparation                           | [ADR 030](../adr/030-demo-workspace-provisioning.md)               |
| End and removal                       | [ADR 031](../adr/031-demo-workspace-retirement.md)                 |
| Limits                                | [ADR 032](../adr/032-demo-limits.md)                               |
| Simulations                           | [ADR 033](../adr/033-simulation-lab.md)                            |

The [API guide](../api/demo-sessions.md) describes the endpoints for a page.

## Isolation

```mermaid
flowchart LR
    A["Visitor A"] -->|"cookie A"| GW["api-gateway"]
    B["Visitor B"] -->|"cookie B"| GW
    D["Developer on this computer"] -->|"explicit header"| GW
    GW <-->|"cookie to workspace"| R[("Redis")]
    GW -->|"secret and workspace ID"| S["Services"]
    S -->|"workspace set on each connection"| DB
    subgraph DB["Each PostgreSQL database"]
        RLS{{"Row-level security"}}
        RLS --- WA["Rows of workspace A"]
        RLS --- WB["Rows of workspace B"]
        RLS --- WD["Rows of the development workspace"]
    end
    S <-->|"events name their workspace"| K[("Kafka")]
```

- The gateway takes the workspace from the session and from nothing else.
- A service believes a workspace ID only from a caller that has proved who it is.
- Every table has a `workspace_id`. PostgreSQL shows and accepts only the rows of the workspace that the connection
  was given. Without one, it shows nothing. A query that forgets the workspace therefore finds too little instead of
  too much.
- Foreign keys and unique constraints contain the workspace. A payment cannot refer to an account of another one, and
  two visitors can use the same idempotency key.
- A worker looks for due work in all workspaces, and then works in exactly one.

All records from before this feature belong to the **development workspace**. No session can ever name it.

## Authorization of a request

```mermaid
sequenceDiagram
    participant P as Page
    participant GW as api-gateway
    participant R as Redis
    participant S as Service
    participant DB as PostgreSQL

    P->>GW: Request with cookie, CSRF token, generation
    GW->>R: Session of hash(cookie)
    alt No session
        GW-->>P: 401 SESSION_REQUIRED
    else Redis does not answer
        GW-->>P: 503 SESSION_STORE_UNAVAILABLE
    end
    GW->>GW: Token right? Generation current? Workspace ready?
    GW->>GW: Endpoint approved? Quota left?
    GW->>S: Request with secret and X-Workspace-Id
    S->>S: Caller known, and allowed to use this endpoint?
    S->>DB: set workspace, then query
    DB-->>S: Only rows of this workspace
    S-->>GW: Answer
    GW-->>P: Answer
```

## Life of a session

```mermaid
stateDiagram-v2
    [*] --> Preparing: Launch
    Preparing --> Ready: All records exist
    Preparing --> Failed: Not finished after 2 minutes
    Ready --> Ready: Continue, up to 2 hours in total
    Ready --> Preparing: Reset, with a new workspace
    Failed --> Preparing: Try again, with a new workspace
    Ready --> Ended: Exit, 30 minutes idle or 2 hours
    Failed --> Ended: Exit or 30 minutes
    Preparing --> Ended: Exit
    Ended --> [*]
```

An ended session cannot be continued. The next launch creates a new workspace with a new ID.

## Preparation

```mermaid
sequenceDiagram
    participant P as Page
    participant GW as api-gateway
    participant A as account-service
    participant W as Worker in account-service
    participant O as Other services

    P->>GW: Launch with a random key
    GW->>A: Launch with hash(key)
    A->>A: Capacity left? Store workspace
    A-->>GW: PROVISIONING
    GW-->>P: Cookie, "Preparing your sandbox"
    W->>A: Claim it with a lease
    W->>O: Register the workspace
    W->>A: Customers and accounts, one transaction
    Note over P: "Creating demo accounts"
    W->>O: Wallets and deposits
    Note over P: "Initializing virtual balances"
    W->>O: Payments and a refund, fixed keys
    Note over P: "Preparing payment activity"
    O-->>W: All notifications have arrived
    W->>A: READY
    P->>GW: Current session
    GW-->>P: READY
```

| Customer       | Checking  | Savings   | Sample payments                                                   |
| -------------- | --------- | --------- | ----------------------------------------------------------------- |
| Alex Morgan    | $8,000    | $0        | $250.00 to Sarah, and $1,000.00 to the own savings account        |
| Sarah Mitchell | $6,000    |           | $120.50 to Daniel, and $5,000.00 to Ethan, **held for review**    |
| Daniel Carter  | $5,000    |           | $75.25 to Olivia, and $10,000.00 to Ethan, **stopped as a risk**  |
| Olivia Bennett | $3,000    | $1,000    | $340.00 to Alex, **refunded**                                     |
| Ethan Brooks   | $2,000    |           | $2,500.00 to Olivia, **declined** because the balance is too small |

Together that is $25,000, and it stays that amount whatever a visitor does. The amounts in the table are the deposits.
Four of the 15 notifications stay unread. The first automatic reconciliation runs about two and a half minutes after
the launch, because more recent records cannot be judged yet. Until then, the page says that there is no run.

Every step can be repeated without a second effect. If a service stops in the middle, the next attempt continues at
the stored stage.

## Simulations

The [Simulation Lab](simulation-lab.md) runs its payments in a second workspace that belongs to the first one. So a
simulation never changes what the dashboard of the visitor shows. This lab is created with the first simulation, and it
ends and disappears together with the workspace. Its payments count against the same limit of 100.

## End and removal

```mermaid
flowchart TB
    A["Active"] -->|"exit, reset or expiry"| B["Retired<br/>no access for the visitor"]
    B --> C["All services are told"]
    C --> D["Payments, outbox and events in progress finish"]
    D -->|"after 1 hour"| E{"Unfinished work in a service?"}
    E -->|"yes"| F["Try again in 30 seconds"] --> E
    E -->|"no"| G["Each service deletes its own records"]
    G --> H["Only the ID remains, and is never used again"]
    L["Late or repeated event"] -.->|"ignored"| H
```

A payment that is being processed when the session ends still reaches a safe outcome. Only the visitor cannot see it
any more.

## Operation

| Question                      | Answer                                                                                       |
| ----------------------------- | -------------------------------------------------------------------------------------------- |
| Which workspaces exist?       | `SELECT id, status, stage, expires_at, last_error FROM demo_workspaces` in `account_db`      |
| How long are records kept?    | One hour after the end (`DEMO_RETENTION`), and longer only while work is unfinished          |
| How large can it get?         | At most 60 stored workspaces (`DEMO_MAX_STORED`). See [small servers](small-server.md)       |
| What if a workspace is stuck? | `last_error` names the service and the reason. The worker keeps trying                       |
| What if Redis restarts?       | Visitors launch again. Old workspaces expire by themselves and count until then              |
| What if a service restarts?   | Nothing is lost. The workers continue, and sessions stay valid                               |
| What if a service is down?    | Launches wait up to two minutes and then fail visibly. Existing records stay correct         |
| What has to be backed up?     | Nothing of the demo. If a backup is restored, workspaces that have ended since are removed soon after |
| Maintenance?                  | None regularly. PostgreSQL reuses the space of deleted rows through autovacuum                |
| How to close the demo?        | `DEMO_MAX_ACTIVE` cannot be 0. Set `DEMO_LAUNCHES_PER_HOUR=1` or stop the gateway            |

| Setting                        | Default | Setting                      | Default |
| ------------------------------ | ------- | ---------------------------- | ------- |
| `DEMO_IDLE_TIMEOUT`            | `30m`   | `DEMO_LIFETIME`              | `2h`    |
| `DEMO_MAX_ACTIVE`              | `10`    | `DEMO_MAX_STORED`            | `60`    |
| `DEMO_RETENTION`               | `1h`    | `DEMO_PROVISIONING_TIMEOUT`  | `2m`    |
| `DEMO_PARALLEL_PROVISIONING`   | `2`     | `DEMO_MAX_CUSTOMERS`         | `20`    |
| `DEMO_MAX_ACCOUNTS`            | `30`    | `DEMO_MAX_PAYMENTS`          | `100`   |
| `DEMO_MAX_PAYMENT_AMOUNT`      | `10000` | `DEMO_LAUNCHES_PER_HOUR`     | `5`     |
| `DEMO_RESETS_PER_HOUR`         | `3`     |                              |         |

The [limits of the Simulation Lab](simulation-lab.md#limits) have settings of their own.

## Known limitations

- Operator functions, such as deciding about held payments, exist only for the development workspace. A payment that a
  visitor sees under review stays there.
- Freezing accounts and changing fraud rules is not possible in the demo. The fraud rules are the same for everybody.
- Two tabs of one browser share a session. Two browsers have two.
- All services trust the account service to manage workspaces. If it were taken over, it could end every demo
  workspace, but not the development workspace.
