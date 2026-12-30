# ADR 003: Service database ownership

- **Status:** Accepted
- **Date:** 2026-12-29

## Context

[ADR 001](001-microservices-architecture.md) requires each service to own its
data. A written rule alone is easy to break: a single join across two services'
tables would couple their schemas and bypass the owner's validation.

Running a separate PostgreSQL server for each service would isolate them
completely, but it would use far more memory and setup on a development machine.

## Decision

Give each service its own database and login. In local development, all of them
run in one PostgreSQL container.

- Each service's login owns its database. It is not a superuser and cannot create
  databases or roles.
- Public access to each database is revoked, so one service's login cannot connect
  to another service's database.
- Each service manages its schema with its own Flyway migrations.
- References to another service's data are plain identifiers without foreign keys.
- Connection settings are configured per service, so a database can move to its
  own server without code changes.

The account, ledger, payment and notification services follow this decision. All except the
account service go further and have two logins: one owns the database and runs migrations, and
the other, used by the running service, cannot change the schema or protected records.

## Adding a database

1. Add the name, users and passwords to `.env.example` and to the `postgres` service in
   `docker-compose.yml`.
2. Create the logins and the database in
   `infrastructure/postgres/init/01-create-service-databases.sh`.
3. Apply it. This also works for an existing installation and keeps its data:

   ```bash
   ./scripts/provision-databases.sh
   ```

The script adds missing settings to `.env` without changing existing ones. It also sets
each login's password to the current value in `.env`.

## Alternatives considered

### One database with a schema per service

This needs less setup, but queries across schemas would be possible after a single
mistaken grant. PostgreSQL cannot query across databases without extra extensions,
so separate databases are a stronger boundary.

### One PostgreSQL server per service

This is closest to a large production system and prevents services from competing
for resources. The added memory and setup bring little benefit in local
development, and this decision does not prevent it later.

## Consequences

**Benefits**

- PostgreSQL enforces the boundary, not only convention.
- Each service can change its schema independently.

**Costs**

- Data from several services must be combined through APIs or events.
- Nothing guarantees that an identifier from another service still exists.
- Locally, one PostgreSQL failure affects every service.
- The account service's login can both change its schema and use its data. Separate
  logins, as in the ledger service, would be safer.
