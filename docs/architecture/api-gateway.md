# API gateway architecture

The gateway is the only entrance for clients. It decides which requests may pass, how many of them,
and what a client learns if a service does not answer. It decides nothing about money.

The [API guide](../api/api-gateway.md) lists the endpoints and errors. This document explains the
design.

## Overview

```mermaid
flowchart LR
    B["Browser on localhost:5173"] --> GW1
    C["Other local clients"] --> GW1
    C --> GW2
    subgraph gateways["api-gateway, one or more instances"]
        GW1["Gateway 1"]
        GW2["Gateway 2"]
    end
    GW1 <-->|"quotas"| R[("Redis")]
    GW2 <-->|"quotas"| R
    gateways --> ACC["account-service"]
    gateways --> PAY["payment-service"]
    gateways -->|"read only"| LED["ledger-service"]
    gateways -->|"read only"| FRA["fraud-service"]
    gateways --> NOT["notification-service"]
    gateways -->|"summary only"| REC["reconciliation-service"]
    OP["Operator"] -->|"never through the gateway"| PAY
    OP --> REC
```

The gateway uses Spring Cloud Gateway on Netty. A few threads serve all requests and never wait, so
a slow service does not hold up requests to the others. It has no database and no business rules, and
does not cache anything. The only shared state is the rate limits and the visitors' sessions in Redis.

## Path of a request

```mermaid
flowchart TB
    A["Request"] --> CID["Accept or create the correlation ID"]
    CID --> CORS{"Origin approved?"}
    CORS -->|"no"| E403["403"]
    CORS -->|"yes"| SESSION{"Session, or local development?"}
    SESSION -->|"no"| E401["401"]
    SESSION -->|"Redis does not answer"| E503C["503"]
    SESSION -->|"yes"| CSRF{"Change with the right token?"}
    CSRF -->|"no"| E403B["403"]
    CSRF -->|"yes"| ROUTE{"Endpoint approved?"}
    ROUTE -->|"no"| E404["404 or 405"]
    ROUTE -->|"yes"| WS{"Current workspace, and ready?"}
    WS -->|"no"| E409["409"]
    WS -->|"yes"| BODY{"Complete JSON body, at most 16 KB?"}
    BODY -->|"no"| E413["408, 413 or 415"]
    BODY -->|"yes"| RATE{"Token left?"}
    RATE -->|"no"| E429["429"]
    RATE -->|"Redis does not answer"| E503A["503"]
    RATE -->|"yes"| CIRCUIT{"Circuit closed?"}
    CIRCUIT -->|"no"| E503B["503"]
    CIRCUIT -->|"yes"| SEND["Send once to the service"]
    SEND -->|"answer"| OUT["Return it unchanged"]
    SEND -->|"no answer"| E502["502 or 504"]
```

Everything that can refuse a request comes before it is sent. A `401`, `403`, `404`, `405`, `408`, `413`,
`415`, `429` or `503` of the gateway therefore always means that no service has seen the request.

## Allowlist

`ApprovedEndpoints` lists each endpoint with its method, exact path, service and rate limit category.
There are no wildcards. A path variable accepts a UUID and nothing else, so encoded slashes, dots and
semicolons cannot lead anywhere. An endpoint without a category does not compile.

The list is code and not configuration, so that a change to it is reviewed and tested like one to any
other rule. Only the addresses of the services can be configured.

## Correlation IDs

The gateway accepts a valid `X-Correlation-Id` or creates a UUID. The ID reaches the services, whose
logs and events contain it, and returns in the response header and in errors of the gateway. It is
kept with the request instead of the thread, because one thread serves many requests in turn.

The log contains one entry for each request with the ID, method, path without parameters, status and
duration. Bodies, idempotency keys and credentials are never logged.

## Calls to the services

| Service        | Connect | Reads | Changes |
| -------------- | ------- | ----- | ------- |
| Payment        | 1 s     | 5 s   | 25 s    |
| All others     | 1 s     | 5 s   | 5 s     |

The payment service may need up to 23 seconds if the services that it asks are slow. The gateway waits
longer than that, so that the client normally gets the payment service's own answer.

### No retries

The gateway sends every request at most once, also reads. This includes a retry that Reactor Netty
performs by default when a connection breaks, which is switched off.

After a lost response, only the client can safely repeat a payment, because it has the idempotency key.
The payment service [recovers](payment-recovery.md) its own open calls without any help.

```mermaid
sequenceDiagram
    actor Client
    participant GW as api-gateway
    participant PAY as payment-service
    participant LED as ledger-service

    Client->>GW: Pay, key K
    GW->>PAY: Pay, key K
    PAY->>LED: Post transfer
    LED-->>PAY: Posted
    PAY--xGW: Answer lost
    GW-->>Client: 502 or 504, outcome UNKNOWN
    Note over GW: No retry
    Client->>GW: Pay, key K
    GW->>PAY: Pay, key K
    PAY-->>GW: 200, the same payment
    GW-->>Client: 200, Idempotent-Replayed: true
```

### Circuit breakers

Each service has its own circuit breaker in each gateway instance. If at least half of the latest 10
calls got no answer, and there were at least 5, the gateway refuses requests to this service for 10
seconds. Then 3 calls decide whether it is available again.

Only a missing answer counts: a refused or broken connection or a timeout. Any answer proves that the
service is reachable. That includes rejections such as `422` and errors such as
`503 LEDGER_SERVICE_UNAVAILABLE`, which the payment service sends after it has settled the payment.

[ADR 023](../adr/023-gateway-failure-handling.md) explains these decisions.

## What happens if something fails

| Failure                               | Reads                   | Changes                                             |
| ------------------------------------- | ----------------------- | --------------------------------------------------- |
| Service stopped                       | `503`                   | `503`, `NOT_PERFORMED`                              |
| Service suspended by its circuit      | `503` with `Retry-After` | `503` with `Retry-After`, `NOT_PERFORMED`          |
| Service too slow                      | `504`                   | `504`, `UNKNOWN`                                    |
| Connection breaks before the answer   | `502`                   | `502`, `UNKNOWN`                                    |
| Redis stopped, frozen or misconfigured | `503`                  | `503`, `NOT_PERFORMED`                              |
| Gateway stopped                       | No connection           | No answer. Repeat it with the same key              |

An outage of the gateway or of Redis stops new requests from clients. It does not touch payments that
are already in progress, because the services never call each other through the gateway.

## Browsers

Only pages of the origins in `GATEWAY_ALLOWED_ORIGINS` may use the gateway. Patterns and `*` are refused
at startup. A page from another origin than the gateway can never use a visitor's cookie. The frontend is
served under the same origin as the API. A request from any other origin gets `403` before it is forwarded. This matters for a local system: without it, any website that the user
visits could send payments to `localhost`.

This protects users of browsers. Other programs can send any `Origin` header.

## Configuration

| Variable                        | Default                 | Meaning                                          |
| ------------------------------- | ----------------------- | ------------------------------------------------ |
| `API_GATEWAY_PORT`              | `8080`                  | Port                                             |
| `API_GATEWAY_ADDRESS`           | `127.0.0.1`             | Address to listen on. See the next section first |
| `GATEWAY_ALLOWED_ORIGINS`       | `http://localhost:5173` | Origins, separated by commas                     |
| `GATEWAY_TRUSTED_PROXIES`       | none                    | Proxies whose `X-Forwarded-For` header is used   |
| `SESSION_COOKIE_SECURE`         | `true`                  | Off only on this computer, for HTTP              |
| `API_GATEWAY_SERVICE_SECRET`    | none, required          | Proves the gateway's identity to the services    |
| `LOCAL_DEVELOPMENT_ACCESS`      | `false`                 | Opens the development workspace on this computer |
| `DEMO_LAUNCHES_PER_HOUR`, `DEMO_RESETS_PER_HOUR` | `5`, `3` | [Limits for visitors](../adr/032-demo-limits.md) |
| `*_SERVICE_URL`                 | `http://localhost:808x` | Address of each service                          |
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_USER`, `REDIS_PASSWORD` | `localhost`, `6379`, `gateway`, none | Redis    |

Timeouts, circuit breakers and quotas are in
[`application.yml`](../../services/api-gateway/src/main/resources/application.yml). Missing or impossible
values stop the gateway at startup.

## Known limitations

- **Visitors are anonymous.** A session separates them from each other, but within a workspace everybody who has
  the session can do everything that the demo offers. There are no user accounts and no roles for customers.
- With `LOCAL_DEVELOPMENT_ACCESS=true`, every program and user of the same computer can read and change the
  development workspace.
- The fraud alerts name the rules that a payment triggered and their points. That is for a demonstration
  dashboard. The gateway cannot tell an analyst from a customer.
- Each gateway instance has its own circuit breakers and finds out by itself that a service is down.
- Before they have a session, visitors behind the same address
  [share a quota](distributed-rate-limiting.md#who-is-a-client).

## Internal services stay private

The six services behind the gateway ask every caller for [a secret](../adr/027-authenticated-service-calls.md).
The secrets travel unencrypted, so the network between the services has to be private. By default they only accept
connections from the same computer. `SERVICE_ADDRESS` changes the address
of all six, and `API_GATEWAY_ADDRESS` that of the gateway.

| Where they run                          | `SERVICE_ADDRESS`                | Rule                                               |
| --------------------------------------- | -------------------------------- | -------------------------------------------------- |
| On one computer or server               | Leave it out                     | Only a reverse proxy on the same server is public  |
| Each in a container of its own          | `0.0.0.0`, inside the container  | A private network without published `ports`        |
| On several servers                      | The server's private address     | A firewall lets only the other services in         |

Never set it to a public address, and never publish the port of a service, of PostgreSQL, Kafka or Redis. In
Docker, a published port also gets past the usual firewall rules of the server.

There is no deployment configuration yet. These rules apply to the one that will come.

## Before a public deployment

The [demo workspaces](demo-workspaces.md) make it possible to let anonymous visitors in. There is no deployment yet,
and at least these things are still missing for one:

1. A reverse proxy with HTTPS that serves the frontend and the gateway under one origin, and its address in
   `GATEWAY_TRUSTED_PROXIES`.
2. A private network, so that only the gateway can reach the services, Redis, Kafka and PostgreSQL. See
   [Internal services stay private](#internal-services-stay-private).
3. Real secrets, `LOCAL_DEVELOPMENT_ACCESS` and `OPERATOR_MODE_ENABLED` off, and `SESSION_COOKIE_SECURE` on.
4. TLS for clients, and encryption and credentials between gateway, services and Redis.
5. A trusted proxy with a [client identity](distributed-rate-limiting.md#who-is-a-client) that cannot be
   forged, or quotas for each user.
6. Protection against attacks from many addresses, which these rate limits do not provide.
7. Redis with a standby instance, because clients cannot do anything without it.
