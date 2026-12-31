# ADR 026: Shared services with separate workspaces

- **Status:** Accepted
- **Date:** 2026-12-31

## Context

Visitors of a public demo should try PayEngine without an account. Each needs customers, balances, a ledger, fraud
rules in action and reconciliation of their own, and none may see or influence what another one does. Up to ten
visitors use the demo at the same time, on a small server that also runs other projects.

The records that already exist belong to development. They have to stay as they are, and no visitor may ever see
them.

## Decision

- **One set of services, many workspaces.** Every business record has a `workspace_id`. All visitors share the seven
  services, the databases, the Kafka topics and Redis.
- **The database decides what is visible.** Each table has row-level security, also for its owner
  (`FORCE ROW LEVEL SECURITY`). A connection is told its workspace through the setting `payengine.workspace`
  whenever it is taken from the pool. With no workspace, nothing is visible and nothing can be stored. A query
  that forgets the workspace therefore returns too little, never too much.
- **Relations cannot cross the border.** Unique constraints include the workspace, and so do foreign keys. A ledger
  entry cannot name an account of another workspace, whatever the application does. Two workspaces can use the
  same email address or idempotency key.
- **Only known workspaces hold records.** Each service has a table `workspaces`, which every record refers to.
- **Workers name their workspace.** A worker finds due work across all workspaces, with a setting that allows
  reading and updating but no inserting. It then processes each item within the item's own workspace.
- **Existing records belong to the development workspace.** It has a fixed ID, and the migrations assign it. It can
  be neither retired nor removed.
- **Removing is a function of the database.** Only `purge_workspace` can delete financial records, and only for a
  demo workspace that is retired and has no unfinished work. The service has no other right to delete them, and
  the triggers that protect the ledger still refuse every single deletion. The ID stays known in
  `purged_workspaces`, so that it can never be used again.

The rules of the fraud engine and the registered test runs are the same for everyone and have no workspace.

## Alternatives considered

### A schema for each workspace

The separation would be just as clear, but every new visitor would need all migrations of six services. The workers
would have to search every schema, and the catalog of the database would grow with each visitor. Development data
would have to move, or be the exception.

### A database or a set of services for each workspace

This is the strongest separation. It also needs seven Java processes and six connection pools for each visitor, about
three gigabytes. One visitor would fill the server.

### Conditions in the queries only

Hibernate filters or a `WHERE` in every statement need no support from the database. But one forgotten condition would
show the money of somebody else, and nothing would notice it. The services also use plain SQL in many places.

### A simulation in the browser

It would be free of charge and perfectly separated, and it would demonstrate nothing of the system.

## Consequences

**Benefits**

- A visitor costs a few hundred rows instead of processes.
- A mistake in a query cannot reveal other records. A test checks for every table that it is separated.
- The same code serves visitors and development.

**Costs**

- Visitors share the processors, the memory and the connections. Limits have to keep one of them from slowing down
  the others.
- Each use of a connection starts with one more short statement.
- The workspace is one value per thread. Code that starts threads has to pass it on, or sees nothing.
- A superuser of PostgreSQL ignores row-level security. The services must never use such a login, and don't.
- A fault in a service affects all visitors at once.
