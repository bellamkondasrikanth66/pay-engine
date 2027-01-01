# Protection of a small server

An open demo invites programs that send thousands of requests. What may they do, and what happens then?

```mermaid
flowchart LR
    V["Visitor"] --> N["Nginx<br/>connections and speed<br/>of one address"]
    N --> Q["Quotas<br/>per address and workspace"]
    Q --> C["Gateway<br/>requests at the same time"]
    C --> S["Service<br/>threads"]
    S --> P["Pool<br/>database connections"]
    N -.->|429| V
    Q -.->|429| V
    C -.->|"429 or 503"| V
```

| Limit                                        | Value                  | Setting                       | Answer                     |
| -------------------------------------------- | ---------------------- | ----------------------------- | -------------------------- |
| Connections of one address                   | 64                     |                               | 429                        |
| Requests of one address                      | 100 in a second, 200 more at once |                    | 429                        |
| Body of a request                            | 16 KB                  |                               | 413                        |
| Each kind of request in a minute             | [See there](../architecture/distributed-rate-limiting.md) |        | 429 `RATE_LIMIT_EXCEEDED`  |
| Requests of one visitor at the same time     | 24                     | `MAX_CONCURRENT_PER_VISITOR`  | 429 `RATE_LIMIT_EXCEEDED`  |
| Requests of everybody at the same time       | 64                     | `MAX_CONCURRENT_REQUESTS`     | 503 `OVERLOADED`           |
| of which only for payments and other changes | 16                     | `MAX_CONCURRENT_RESERVED`     |                            |
| Visitors at the same time                    | 10, on a server **5**  | `DEMO_MAX_ACTIVE`             | 503 with the time to wait  |
| Simulations at the same time                 | 5, on a server **2**   | `SIMULATION_MAX_RUNNING`      | 503                        |
| Demos of one address in an hour, resets, lifetime, amount and number of payments | [See there](../adr/032-demo-limits.md) | `DEMO_...` | |
| Threads of a service, connections to its database | 100 and 10        | `DB_POOL_SIZE`                | The request waits for at most 2 s |
| Memory and processes of each container       | [See there](resources.md#limits) |                     | Docker ends the container and starts it again |

The stricter values for a server are set when [a release](deployment.md) creates its settings.

## An overload never costs money

**What the gateway refuses, no service has seen.** So `OVERLOADED` is as clear as an answer can be: nothing
happened. That is the difference to 502 and 504, where
[nobody knows](../architecture/payment-orchestration.md). The check is before the first service and not in the middle
of a payment.

**What was accepted is never dropped.** There is no queue that could be emptied. An accepted payment is a row in the
database, and [recovery](../architecture/payment-recovery.md) completes it.

**Changes come first.** Of the 64 places, reading may use only 48. A page that is reloaded too often cannot keep
somebody from repeating a payment with an uncertain result.

**Refusing is better than waiting.** Requests that wait need memory, and people press the button again meanwhile. So
there is no waiting line in the gateway. The answer says `Retry-After: 2`.

The tests show this with a service that answers slowly, see `ConcurrencyLimitIT`: the request after the last place is
refused, a payment still gets through, and every place is free again afterwards, also after errors and when the
visitor has gone.

## Why these values

With ten visitors, [the measurement](resources.md#memory) needed 1.2 processors on average and 49 database connections. Five
visitors are a good half of that, which leaves room on two processors for monitoring and a backup. 64 requests at the same
time are more than the six pools with 55 connections can process, so a higher value only makes everybody slower.

**This is an estimate for a server, from a laptop.** `payengine_gateway_errors_total{code="OVERLOADED"}` and the
alert [GatewayOverloaded](../observability/troubleshooting.md#gatewayoverloaded) show if it is too strict.

## What this does not stop

- **Many addresses at once.** With five visitors, five people can occupy the demo. That is the price for a small server,
  and nobody loses data by it. Other visitors read when they can try again.
- **A flood of data.** If it fills the line to the server, no program on that server can help. Only a provider in front of
  it can, such as AWS Shield Standard with CloudFront, or Cloudflare. That is a decision for the public deployment.
- Connections that are opened and never used are ended by Nginx after 10 seconds, but still need a place.
