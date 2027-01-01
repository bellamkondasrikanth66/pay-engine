# Distributed rate limiting

Every gateway instance counts in the same Redis. A client therefore has one quota, however many
instances there are and whichever of them it uses. The [API guide](../api/api-gateway.md#rate-limits)
lists the quotas and response headers.

## Algorithm

Each client has one token bucket for each category. A request takes a token. Without one, it is refused
and never reaches a service. Tokens return at a constant rate until the bucket is full.

```mermaid
sequenceDiagram
    actor Client
    participant G1 as Gateway 1
    participant G2 as Gateway 2
    participant R as Redis
    participant PAY as payment-service

    Note over R: 1 token left
    Client->>G1: Payment A
    Client->>G2: Payment B
    G1->>R: Run token-bucket.lua
    G2->>R: Run token-bucket.lua
    Note over R: One script after the other
    R-->>G1: Allowed, 0 left
    R-->>G2: Refused, 2 s until the next
    G1->>PAY: Payment A
    G2-->>Client: 429, Retry-After: 2
```

For `PAYMENT_CREATION`, that means 30 requests per minute and a burst of 10:

- After a pause, 10 requests are possible at once.
- Then one more becomes possible every 2 seconds, not 30 at the start of the next minute.
- An empty bucket is full again after 20 seconds.

Within any minute, a client can therefore send at most 40 payments: the 10 saved ones and 30 new ones.

### Exactness

[`token-bucket.lua`](../../services/api-gateway/src/main/resources/scripts/token-bucket.lua) reads,
decides and writes as one step. Redis runs no other command in between, so two gateways cannot take the
same token, and a bucket never goes below zero.

One token has as many units as its period has milliseconds. With 30 requests per 60,000 ms, a token has
60,000 units, and every millisecond returns 30. All calculations use whole numbers, so no time is lost
through rounding.

### Time

Only the clock of Redis counts. Gateways with wrong clocks still share a correct quota. If the clock of
Redis is set back, the time since a client's last request is not counted. It never gets tokens for it.

`Retry-After` and `X-RateLimit-Reset` are rounded up to whole seconds. A client that waits this long is
never too early.

## Data in Redis

| Property | Value                                                                              |
| -------- | ---------------------------------------------------------------------------------- |
| Key      | `payengine:rate-limit:<category>:<client>`                                         |
| Value    | Remaining units, and when they were calculated                                     |
| Expiry   | When the bucket would be full, which means the same as no key. With the default quotas, that is at most 20 seconds, and an hour for launches and resets |

Keys disappear by themselves, so their number depends only on recent clients. The
[sessions of demo visitors](../adr/029-anonymous-visitor-sessions.md) are in the same Redis, with keys that begin with
`payengine:session:`. Redis contains no balances, payments, idempotency keys or anything else that has to survive.

| Setting          | Value                                 | Reason                                                 |
| ---------------- | ------------------------------------- | ------------------------------------------------------ |
| Version          | `8.2.13-alpine3.22`                   | Runs natively on Apple Silicon and Intel               |
| Address          | `127.0.0.1:${REDIS_PORT}`             | Not reachable from other computers                     |
| Persistence      | None                                  | Quotas and visits may end with a restart               |
| Memory           | 32 MB for data, 64 MB for the container | Enough for far more clients than one computer has    |
| When it is full  | `noeviction`                          | Deleting a bucket would give its client a new quota. New clients get `503` instead |
| Login            | One user with a random password       | May only use the keys of quotas and sessions, with the few commands that the gateway needs. `KEYS`, `CONFIG` and `FLUSHALL` are refused |

**After a restart of Redis, all quotas are full again**, which allows one additional burst for each client. Visitors
have to launch the demo again. How many workspaces exist is counted in PostgreSQL and stays correct.

## Who is a client

A visitor with a [session](demo-workspaces.md) is a client, whatever the address is. For everybody else, and for new
sessions, the address at the other end of the network connection identifies a client:

- This computer is one client, whether as `127.0.0.1` or `::1`.
- An IPv4 address is one client.
- An IPv6 network (`/64`) is one client, because one computer can use all of its addresses.

`X-Real-IP`, `Forwarded`, `X-User-Id`, `X-Account-Id` and `X-Client-Id` are ignored, and by default
`X-Forwarded-For` as well. Anyone could send a new value with every request and would never be limited.

An address is not a person. Everybody behind the same router shares a quota, and somebody with many
addresses has many. The quotas stop a program that runs wild and simple abuse, but not an attack from
many computers. They do not replace authentication.

Behind a reverse proxy, all clients would look like one. `GATEWAY_TRUSTED_PROXIES` lists the addresses or
networks of such proxies. Only if the request comes from one of them, the gateway reads `X-Forwarded-For`, from its end:
the last address that is not a proxy's is the client. Whatever a client has written there itself comes before and is
ignored.

## Without Redis

**No request passes without a counted token.** If Redis is stopped, does not answer within a second or
refuses the login, the client gets `503 RATE_LIMITER_UNAVAILABLE`, for reads as well. The gateway
reports that it is not ready and reconnects by itself, at the latest after about two seconds.

The first call after a start is the slowest, because Java still loads the code for it. So the gateway asks once before it
reports that it is ready. Otherwise, the first visitor could be refused on a busy computer.

This differs from the rate limiter of Spring Cloud Gateway, which admits every request without Redis.
[ADR 022](../adr/022-redis-rate-limiting.md) explains why PayEngine has its own.

Payments that have already started continue, because the services do not use Redis.

## Change a quota

In [`application.yml`](../../services/api-gateway/src/main/resources/application.yml):

```yaml
payengine:
  gateway:
    rate-limits:
      payment-creation: {requests: 30, per: 1m, burst: 10}
```

Or for one start, here with 5 payments per minute:

```bash
java -jar services/api-gateway/target/api-gateway-0.1.0-SNAPSHOT.jar \
  --payengine.gateway.rate-limits.payment-creation.requests=5
```

All instances need the same values. Each category must have a quota, and `0` is refused, so a mistake
cannot mean "unlimited".

## How it is tested

The integration tests use a real Redis container with the same start script and login as development:

- 100 simultaneous requests with a burst of 10: exactly 10 reach the service.
- The same through two gateways with a burst of 20: exactly 20.
- Refill, headers, expiry and independent categories and clients, without waiting for real time.
- Redis that stops, freezes, is missing at startup or refuses the password, and the recovery.
