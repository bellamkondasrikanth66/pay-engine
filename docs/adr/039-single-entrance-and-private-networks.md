# ADR 039: One entrance and private networks

- **Status:** Accepted
- **Date:** 2027-01-01

## Context

The services trust callers that know [a secret](027-authenticated-service-calls.md), and these secrets travel without
encryption. Kafka asks nobody for credentials. So the network between the containers is part of the protection. The
session cookie needs HTTPS and one common address for the page and the API. And Docker opens a published port even if
the firewall of a server forbids it.

## Decision

**Nginx is the only container with a published port.** It ends HTTPS, delivers the page and passes `/api/` to the
gateway. There is no list of services in it: what may be reached is still decided
[by the gateway](021-centralized-api-gateway.md), in one place.

- **Six networks instead of one.** A container is only in those that it needs. All except the one with the published
  port are `internal`: nothing in them reaches the internet or is reached from there. Somebody who takes over the web
  server finds the gateway, but no database.
- **Nginx replaces everything that a visitor could claim about the connection.** The gateway believes
  `X-Forwarded-For` only from the network that it shares with Nginx, and that network contains nothing else. Without
  this, an invented address would give a [new quota](022-redis-rate-limiting.md).
- **No request is sent twice by the proxy,** even if a connection breaks.
- **Errors of the proxy are honest.** If the connection to the gateway is lost, nobody knows whether a payment was
  made. The answer says exactly that, in the same form as [the gateway's own](023-gateway-failure-handling.md).
- **Internal paths get "404" at the entrance** instead of the page. The gateway would refuse them as well.

## Alternatives considered

### The gateway serves the page and HTTPS itself

One container less, about 8 MB. Spring would then deliver files, compress them and hold connections to slow browsers
with its much larger memory, and the container with the public port would be the one that knows secrets.

### Traefik or Caddy

Both can fetch public certificates automatically, which is attractive for a later server. Traefik finds its targets
through the Docker socket, which is equal to administrator rights. Caddy would work as well. Nginx was chosen because it
needs the least memory and its limits for slow clients are well known. The certificate is only a file, so a program for
public certificates can be added without changing anything else.

### One internal network for all

Simpler, and it is the usual choice. Every container could then open connections to PostgreSQL, Redis and Kafka.

## Consequences

- There is no way to look into PostgreSQL or Kafka from outside. `./scripts/deploy-local.sh compose exec` is the way.
- The services cannot call anything on the internet. They do not need to.
- The network of Nginx and the gateway has a fixed range of addresses, because the gateway has to know it. Two
  deployments on one computer need different ones.
- Traffic between the containers is not encrypted. That is acceptable on one computer, and not between several.
