# Security architecture

PayEngine moves virtual money only, but it treats records as if they mattered: nobody may see or change what belongs
to somebody else. This document describes who can reach what, how that is enforced, and what a server needs.
Release `1.0.0-rc.1` is public, and [some points are still open](#public-deployment).

## Who can do what

| Who                    | Proves it with                                  | Can use                                                    | Cannot use                                              |
| ---------------------- | ----------------------------------------------- | ---------------------------------------------------------- | ------------------------------------------------------- |
| Anybody                | Nothing                                         | The welcome page, a launch, the health of the gateway      | Any record                                              |
| Demo visitor           | [Session cookie](../adr/029-anonymous-visitor-sessions.md) | [Approved endpoints](../api/api-gateway.md#approved-endpoints), in the own workspace, and ten fixed [simulations](simulation-lab.md) | Deposits, account status, fraud rules, reviews, cases, other workspaces |
| Service                | [Its own secret](../adr/027-authenticated-service-calls.md) | The endpoints that each other service lists for it   | Everything else, and operator functions                 |
| Developer              | A direct request from the same computer         | The development workspace, only with `LOCAL_DEVELOPMENT_ACCESS=true` | Workspaces of visitors                        |
| Operator               | [Name and password](manual-review.md#operator-protection), from the same computer | Reviews, cases and test evidence of the development workspace | Workspaces of visitors               |

Everything that is not listed is refused. The gateway and each service have such a list of their own, so a mistake in
one of them does not open the other.

## Layers

```mermaid
flowchart TB
    B["Browser"] -->|"HTTPS"| P["Reverse proxy<br/>page and API, one address"]
    P --> G
    subgraph private["Private network: no published ports"]
        G["api-gateway<br/>session, CSRF, endpoint list, quotas"]
        G -->|"secret + workspace"| S["Services<br/>caller list, validation, limits"]
        S -->|"own login, workspace set"| D[("PostgreSQL<br/>row-level security,<br/>constraints, triggers")]
        S <--> K[("Kafka")]
        G --> R[("Redis<br/>hashed sessions, quotas")]
    end
    O["Operator, developer"] -.->|"only on the same computer"| S
```

The proxy is [Nginx in the container `web`](../deployment/reverse-proxy.md). In development, Vite takes its place.

| Attempt                                     | What stops it                                                                                       |
| ------------------------------------------- | --------------------------------------------------------------------------------------------------- |
| Guess or change a session                   | 256 random bits. Only a hash is stored, and a prepared cookie is never adopted                      |
| Choose another workspace                    | It comes from the session. The gateway removes `X-Workspace-Id` and credentials that a client sends |
| Use the ID of a foreign record              | Row-level security: it does not exist there, so the answer is `404`                                 |
| Pay to or refund from another workspace     | The account check, and foreign keys that include the workspace                                      |
| Send a request from another website          | `SameSite=Strict`, the CSRF token, and a list of allowed origins                                    |
| Go on in a workspace that was reset         | The generation, which has to be current                                                             |
| Post to the ledger from outside             | Neither the gateway nor the ledger's list of callers offers it to a client                          |
| Fill the database or occupy all workspaces  | [Limits](../adr/032-demo-limits.md) that are counted in the same transaction as the record          |
| Cause a failure or choose what a simulation does | No endpoint accepts an amount, an account or a failure. The gateway removes the internal header, and the payment service takes it only from the account service. See [ADR 034](../adr/034-controlled-failures.md) |
| Open or change simulated payments           | They are in a second workspace, which no session can name                                           |
| Slow others down with simulations           | One run for each visitor, five for all, and [more limits](simulation-lab.md#limits)                  |
| Send a huge or endless request              | 16 KB and 10 seconds for a body, at the gateway                                                     |
| Pretend another address to get a new quota  | `X-Forwarded-For` counts only from `GATEWAY_TRUSTED_PROXIES`                                        |
| Forge an event                              | Only the private network. Events never move money, but could cause false notifications and findings     |

If a check cannot be made, the answer is no. Without Redis, the gateway knows no session and answers `503`. It never
falls back to the development workspace.

## Response headers

The gateway answers every request with `Cache-Control: no-store`, `X-Content-Type-Options: nosniff`,
`X-Frame-Options: DENY`, and a policy that forbids a browser to run anything from it.

The page needs more. [`security-headers.config.ts`](../../frontend/security-headers.config.ts) contains what the web
server has to send with it:

- **Content security policy:** scripts, fonts and requests only from the page's own address, and no `eval`. The one
  inline script, which chooses the theme, is allowed by its hash. Styles may be inline, because menus and charts set
  their position that way.
- No frames, no referrer, and no guessing of content types.

The [browser tests](../frontend/testing.md) use the built page with exactly these headers, and fail as soon as it needs
something that they forbid. Nginx adds `Strict-Transport-Security` for every name except `localhost`.

## Logs

Neither the gateway nor a service logs a cookie, a token, a secret, a password or a request body. Logs contain IDs of
records and correlation IDs. Names and email addresses in the demo are invented, but a visitor could type real ones
into the form for a customer. They are deleted with the workspace, an hour after the visit. As a second protection, what
looks like a secret or an email address is [masked](../observability/centralized-logging.md#what-is-not-in-the-logs)
before a line is written.

## Monitoring

On a server, metrics need a [token of their own](../adr/036-protected-metrics.md), which opens nothing else. In
development, this computer can read them without it. Traces contain no
[content of a request](../observability/distributed-tracing.md#what-is-never-recorded). Grafana, Prometheus and the
other containers are optional, listen on this computer only and have
[no special rights](../observability/overview.md#security). On a server, they must stay as private as the services.

## Development and deployment

| Setting                         | Development, [`.env.example`](../../.env.example) | Containers, [`docker-compose.deploy.yml`](../../docker-compose.deploy.yml) |
| ------------------------------- | ------------------------------- | ------------------------------------------------------------- |
| `LOCAL_DEVELOPMENT_ACCESS`      | `true`                          | `false`                                                       |
| `SESSION_COOKIE_SECURE`         | `false`, because there is no HTTPS | `true`                                                     |
| `OPERATOR_MODE_ENABLED`         | `false`, on request `true`      | `false`                                                       |
| `GATEWAY_ALLOWED_ORIGINS`       | `http://localhost:5173`         | The public address. If it is missing, the page cannot change anything |
| `GATEWAY_TRUSTED_PROXIES`       | Empty                           | The proxy. If it is missing, all visitors share one quota     |
| Service secrets                 | Random, from `init-env.sh`      | Random. If one is missing, short or used twice, the services that need it do not start |
| Passwords                       | Random, from `init-env.sh`      | Random. If one is missing, the service cannot connect         |
| Listens on                      | This computer only              | This computer, or a private network                           |

**The defaults in the code are those of a server.** A setting that is forgotten makes PayEngine refuse, not open up.
The two settings that relax something stop the start unless the program listens on the same computer only.

They cannot recognise a reverse proxy on that computer, though. So never put one in front of a gateway that has
`LOCAL_DEVELOPMENT_ACCESS=true`. As a second barrier, requests with a proxy's headers or another host name get no
development access. Docker Desktop is such a proxy: a container that deliberately asks for `localhost` counts as a local
program, so only run containers that you trust next to this setting.

### Private network

The secrets between the services travel without encryption, and Kafka asks nobody for credentials. The network between
them therefore has to be private:

- Only the proxy has a public port. Never publish one for a service, PostgreSQL, Kafka or Redis. Docker opens a
  published port even if the firewall of the server forbids it.
- With containers, use one internal network, and `SERVICE_ADDRESS=0.0.0.0` within it. Without containers, leave
  `SERVICE_ADDRESS` out, so that everything stays on `127.0.0.1`.
- Other projects on the same server must not join this network.
- Between several servers, use an encrypted private network, such as WireGuard.
- Operator functions need a request from the same computer. In a container, that means from inside it.

[Internal services stay private](api-gateway.md#internal-services-stay-private) lists the addresses for each case.

## Public deployment

The [demo workspaces](demo-workspaces.md) make it possible to let anonymous visitors in. The public demo runs on one server
behind a [Cloudflare Tunnel](../deployment/server-architecture.md#the-public-demo). State of each point:

1. **Done:** a name, and a certificate that browsers know. Cloudflare has both. A redirect from `http://` is
   [still missing](../PROJECT_HANDOVER.md#check-on-the-server).
2. **Done:** no open port for the web. Nginx listens on `127.0.0.1` only, and the tunnel connects from the inside. The firewall
   of the server is a setting at AWS, which this repository cannot show.
3. **Partly:** Cloudflare stands in front of the server. [Limits](../deployment/resource-protection.md) for each address also need
   the [real address of a visitor](../deployment/reverse-proxy.md#addresses-of-visitors).
4. **Open:** a safe place for the secrets of the server. They are [files without encryption](../deployment/configuration.md#limits).
5. **Open:** a receiver for the [alerts](../observability/alerting.md#sending-alerts-somewhere). They can be sent to a webhook,
   which was only tried with a receiver on the same computer.
6. **Open:** a place for [backups](../deployment/backup-and-restore.md#backups-in-another-place) outside of the server.
7. **Open:** a review by somebody who did not write it. There has been none.

## Known limitations

- A service that is taken over can read and change every workspace that it can name.
- A superuser of PostgreSQL ignores row-level security. No service uses one.
- Everybody who can use the browser of a visitor can use the demo session in it.
- Visitors share processors, memory and connections. Quotas limit how much one of them can slow down the others.
