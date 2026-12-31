# ADR 029: Anonymous visitor sessions

- **Status:** Accepted
- **Date:** 2026-12-31

## Context

Visitors use the demo without an account. The gateway still has to know which workspace a request belongs to, and
nobody may choose or guess the workspace of somebody else.

## Decision

- **An opaque session in Redis.** The browser gets a cookie with 256 random bits. Redis stores the session under the
  SHA-256 hash of that token, so its content does not open any session. The session names the workspace, and no
  request can name one itself. The browser never learns the ID.
- **Spring Security decides who gets in.** Its reactive filter chain reads the session, checks the CSRF token and
  refuses everything that is not explicitly allowed.
- **The cookie** is `HttpOnly`, `SameSite=Strict` and `Secure`, and its name starts with `__Host-`. `Secure` can only
  be switched off on a gateway that listens for its own computer.
- **CSRF token.** Each session has a second random value. The page reads it from the session endpoint and repeats it
  in `X-CSRF-Token` with every change.
- **The token is always created by the gateway.** A cookie that somebody has prepared is never adopted.
- **Two ends.** A session ends after 30 minutes without activity and after two hours in any case. The account
  service calculates both times, and Redis removes the session at that moment. **Reading does not count as
  activity.** Only the request `extend` does, which the page sends when somebody really uses it.
- **Every reset increases a generation.** The page sends it as `X-Workspace-Generation`. A tab that still shows the
  old workspace gets an error instead of changing something in the new one.
- **Development access is separate.** It needs `LOCAL_DEVELOPMENT_ACCESS=true`, a direct request from the same
  computer, and the header `X-Development-Access: true`. A visitor without a session never gets there by accident.
- **Without Redis, nobody gets in.** The gateway answers with 503.

## Alternatives considered

### JSON Web Tokens

The gateway would not need Redis for them. But they cannot be ended before they expire, unless a list of ended
tokens is stored somewhere, which is a session again.

### Spring Session

It stores a session as a set of attributes and extends it with every request, also with the regular requests of an
open page. The workspace, both ends and the generation have to change together, which one small script does.

### The token in localStorage

Every script on the page could read it. A cookie with `HttpOnly` cannot be read by any.

### A new cookie with every reset

If the response got lost, the visitor would be locked out. A reset gives no additional rights, so nothing is gained.

## Consequences

- Redis keeps nothing on disk. If it restarts, visitors have to launch the demo again. Their old workspaces expire by
  themselves, and the limits in PostgreSQL still hold.
- The page and the API must have the same origin. A reverse proxy serves both, and Vite does so in development.
- Behind a proxy, `GATEWAY_TRUSTED_PROXIES` has to name it. Otherwise all visitors share the limit for launches.
- A new session costs one hash of some 300 bytes in Redis.
