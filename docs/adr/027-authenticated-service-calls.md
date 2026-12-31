# ADR 027: Authenticated calls between services

- **Status:** Accepted
- **Date:** 2026-12-31

## Context

Until now, the services trusted every request that reached them, because they only listened on one computer. With
separate workspaces, each request also says whose records it is about. If anybody could send such a request, the
separation in the database would be worth nothing.

## Decision

- **Every caller proves who it is.** Services authenticate with HTTP Basic, checked by Spring Security. The gateway,
  the account, the ledger, the payment and the reconciliation service each have a random secret of their own. The
  fraud and the notification service call nobody and have none.
- **Each service lists its callers.** `EndpointAccessConfiguration` names for every endpoint who may use it.
  Whatever is not listed is refused. The gateway, for example, cannot post anything to the ledger.
- **Only an authenticated service can name a workspace**, in the header `X-Workspace-Id`. Without a valid one, the
  request ends with 400. The gateway removes whatever a client says about itself and sets both headers itself.
- **Missing secrets stop the service.** It does not start if a secret is missing, short, or the same as another
  one. `scripts/init-env.sh` creates them.
- **Local development is an explicit exception.** With `LOCAL_DEVELOPMENT_ACCESS=true`, requests without
  credentials are accepted if they come directly from the same computer. They always use the development
  workspace. The default is off, and a service that listens for other computers refuses to start with it.
- **Operator functions stay as they are.** They have credentials of their own, work only locally, and always use the
  development workspace. The secret of a service does not open them.

The secrets are compared through their SHA-256 hashes and in constant time. A slow password hash protects short
passwords that people choose. Here it would only delay every call.

## Alternatives considered

### Trust the network

A private network is still required, because Basic credentials are readable without TLS. On its own, it would let
every container that shares the network act as any service for any workspace.

### Signed tokens (JWT)

A token could carry the workspace in a form that nobody can change on the way. It needs keys, their distribution and
rotation, and an answer to replay, for calls between processes on one server. The signature would protect against
somebody who can already read the network, and who would see the financial records anyway.

### Mutual TLS

It is the strongest choice across several servers. Seven certificates and their renewal are too much for one small
server. A platform that offers it can add it without a change to the services.

### One secret for all services

It is simpler, but the gateway, the only program that faces the internet, could then call every internal endpoint.

## Consequences

- A program that gets into the private network cannot read or change anything without a secret.
- A service that is taken over can still do what it is allowed to do, in any workspace.
- To replace a secret, the services that know it have to be restarted.
- Traffic between the services must stay in a private network, or be encrypted by the platform.
- The guides that call a service directly work only with `LOCAL_DEVELOPMENT_ACCESS=true`.
