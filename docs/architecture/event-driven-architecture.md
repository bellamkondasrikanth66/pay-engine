# Event-driven architecture

The payment and ledger services announce what happened as events in Apache Kafka. Other
services react to them without being called. This document gives the overview, and these
describe the parts:

- [Transactional outbox](transactional-outbox.md): how events are stored and published
- [Kafka event contracts](kafka-event-contracts.md): topics, keys and message format
- [Event delivery guarantees](event-delivery-guarantees.md): duplicates, order, failures
  and dead letters

## What exists today

```mermaid
flowchart LR
    PAY["payment-service"] --> PDB[("payment_db<br/>with outbox")]
    LED["ledger-service"] --> LDB[("ledger_db<br/>with outbox")]
    PAY -->|"post transfer (HTTP)"| LED
    PDB -.->|"publisher"| PT[["payengine.payment.events.v1"]]
    LDB -.->|"publisher"| LT[["payengine.ledger.events.v1"]]
    PAY -->|"assess risk (HTTP)"| FRA["fraud-service"]
    PT -.-> NOT["notification-service"]
    PT -.-> FRA
    FRA --> FDB[("fraud_db")]
    NOT --> NDB[("notification_db")]
    NOT -.->|"events it cannot process"| DLT[["…notification.dlt"]]
    FRA -.->|"events it cannot process"| FDLT[["…fraud.dlt"]]
    PT -.-> REC["reconciliation-service"]
    LT -.-> REC
    REC --> RDB[("reconciliation_db")]
    REC -.->|"events it cannot process"| RDLT[["…reconciliation.dlt<br/>one for each topic"]]
```

Notifications come from payment events only. Creating them from both topics would tell
customers everything twice.

The reconciliation service reads both topics and compares them. Events only tell it where to
look. Whether something is really wrong is decided by asking the services. See
[Financial reconciliation](financial-reconciliation.md).

The fraud service learns from payment events how payments ended. Its decision about a payment
is an HTTP answer and never waits for an event. See
[What the engine remembers](fraud-detection-engine.md#what-the-engine-remembers).

## What events are used for, and what not

Money moves through HTTP calls, as before. The payment service asks the ledger for a
transfer and needs the answer, so an event would only make the customer wait. Its
[recovery worker](payment-recovery.md) also stays as it is. It works on the state in its own
database and does not depend on Kafka.

Events tell others about facts that are already committed. A consumer can never undo or
delay a payment.

## From a payment to a notification

```mermaid
sequenceDiagram
    actor Client
    participant PAY as payment-service
    participant DB as payment_db
    participant K as Kafka
    participant NOT as notification-service
    participant NDB as notification_db

    Client->>PAY: Pay
    PAY->>DB: Commit COMPLETED and its event together
    PAY-->>Client: 201 Created
    loop Every second
        PAY->>DB: Claim the next event
        PAY->>K: Send
        K-->>PAY: Acknowledged
        PAY->>DB: Mark as published
    end
    K->>NOT: Deliver
    NOT->>NDB: Commit event ID and notifications together
    NOT->>K: Commit offset
```

The client's answer does not wait for Kafka. If Kafka is down, the payment still succeeds
and the event waits in the database.

## Kafka in local development

`docker-compose.yml` runs one Kafka 4.4 broker in KRaft mode, so there is no ZooKeeper. One
process is both broker and controller.

| Setting            | Value                                                                       |
| ------------------ | --------------------------------------------------------------------------- |
| Address            | `localhost:9092`, reachable from this machine only                          |
| Address in Docker  | `kafka:19092`                                                               |
| Memory             | 256 MiB heap, and at most 768 MiB for the container                         |
| Data               | The volume `kafka-data`, which survives restarts                            |
| Automatic topics   | Disabled. [`create-topics.sh`](../../infrastructure/kafka/create-topics.sh) is the only source of topics |

Start it and create the topics with:

```bash
./scripts/provision-kafka.sh
```

With a single broker there are no replicas. If its disk is lost, events that were already
published are lost with it. Several brokers would solve this, but they would add nothing to
learning or testing on one machine.

An optional web interface shows topics, messages and consumer groups. It is read-only and
needs up to 512 MiB more memory:

```bash
docker compose --profile tools up -d kafka-ui
```

Open <http://localhost:8090>. Stop it with `docker compose stop kafka-ui`.

## Following one request

A correlation ID connects the steps. It is accepted or created by the payment service,
forwarded to the account, fraud and ledger services, and stored in the events of the payment and
ledger services. The payment, fraud, ledger, notification and reconciliation services write it to every log line that belongs to the request. The
account service does not log it yet.
