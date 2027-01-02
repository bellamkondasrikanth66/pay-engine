# Reverse proxy

Nginx in the container `web` is the only way in. Its configuration is in
[`infrastructure/nginx`](../../infrastructure/nginx/nginx.conf).

## Paths

| Path                                                        | Answer                                                        |
| ----------------------------------------------------------- | ------------------------------------------------------------- |
| `/api/...`                                                  | From the gateway, which has the list of approved requests     |
| `/assets/...`                                               | A file of the page, or 404. Browsers keep it for a year, because its name changes with its content |
| `/actuator`, `/internal`, `/swagger-ui`, `/v3`, `/webjars`  | 404                                                           |
| Hidden files such as `/.env`                                | 404                                                           |
| `/healthz`                                                  | 200, for the health check of the container                    |
| Everything else                                             | The page, which shows its own "not found" for unknown addresses |

Only `GET` and `HEAD` are possible outside of `/api/`. There are no WebSockets in PayEngine. The page asks regularly
instead.

## HTTPS

TLS 1.2 and 1.3 with a certificate from `.deploy/tls/`. `init` creates one that is valid for 397 days, for the host in
`PUBLIC_ORIGIN` and `localhost`. It is not an authority: whoever trusts it does not trust anything else with it.

HTTPS is not optional here, not even on one computer. The session cookie is called `__Host-payengine-session` and has
the attribute `Secure`, and the gateway refuses to start [without it](../architecture/security.md#development-and-deployment).

`Strict-Transport-Security` is sent for every name except `localhost`. Browsers remember it for a name with all its
ports, so it would make `http://localhost:5173` of the development environment unusable.

## Headers of the page

The browser tests of the frontend and Nginx use the same source, `frontend/security-headers.config.ts`. While the image
is built, [`write-headers.mjs`](../../infrastructure/nginx/write-headers.mjs) turns it into configuration. Scripts from
other addresses, inline scripts and frames are not allowed.

## Addresses of visitors

Quotas without a session count for each address. So Nginx **replaces** `X-Forwarded-For`, `X-Forwarded-Proto` and
`X-Forwarded-Host` with what it sees itself, and removes `X-Real-IP`, `Forwarded`, `Via` and `X-Development-Access`.
The gateway believes them from the network `edge` only.

If [another proxy of the same server](server-architecture.md#name-and-certificate) stands in front, `FRONT_PROXY=host` lets
Nginx take the address from its `X-Forwarded-For`. Only connections from this computer itself are believed.

**This includes Cloudflare Tunnel.** `cloudflared` connects from the server itself, so without `FRONT_PROXY=host` all visitors
seem to have one address. They would share the quota of five launches in an hour. Cloudflare adds the address that it sees
at the end of `X-Forwarded-For`, and Nginx believes only this last one.

On Docker Desktop, all visitors seem to have the same address, because its own network layer is in between. They share
one quota for launching demos. On a Linux server without another proxy, Nginx normally sees the real address.

## Limits

| Limit                         | Value                    | Reason                                                            |
| ----------------------------- | ------------------------ | ----------------------------------------------------------------- |
| Body of a request             | 32 KB                    | The gateway allows less and explains it. Above 32 KB, Nginx answers 413 |
| Connections from one address  | 64                       | One slow visitor must not use all of them                         |
| Requests to `/api/` from one address | 100 in a second, and 200 more at once | [Protects the gateway](resource-protection.md)  |
| Time for headers and body     | 10 s each                | Slow clients                                                      |
| Waiting for the gateway       | 30 s                     | Longer than the gateway waits itself, so its answer arrives       |

## Errors

If Nginx cannot reach the gateway, or the connection breaks, the answer has the form of the gateway's own errors:

```json
{
  "title": "Connection to service lost",
  "status": 502,
  "code": "BAD_GATEWAY",
  "outcome": "UNKNOWN",
  "detail": "PayEngine cannot be reached at the moment. A change that was just sent may still be processed."
}
```

`outcome: UNKNOWN` tells the page to look for the result, and to repeat the request only with the same idempotency key.
Nginx never sends a request a second time on its own.

## Logs

One line for each request: time, method, path, status, duration and correlation ID. No address of a visitor, no query
string, cookie or body. An **error message of Nginx itself does contain the address**, for example if a connection
breaks.
