# ADR 031: Ending and removing demo workspaces

- **Status:** Accepted
- **Date:** 2026-12-31

## Context

A visit ends after a reset, an exit, 30 minutes without activity or two hours. At that moment, a payment may still be
on its way, and events may still be in Kafka. The ledger's history cannot be changed, but the databases must not
grow with every visitor forever.

## Decision

Losing access and losing the records are two separate steps.

1. **Ended.** The gateway refuses the visitor at once. The account service marks the workspace as retired and tells
   the five other services. They accept nothing new from a visitor there, but finish what has begun: recoveries,
   outbox, events and wallets.
2. **Removed.** One hour later, every service deletes its own records of the workspace. The function
   `purge_workspace` in each database refuses this for an active workspace, for the development workspace, and as
   long as there is unfinished work. The worker then tries again later.

What stays is one row with the ID in `purged_workspaces`. An ID is never used again, and a late event that names it
is ignored.

**The ledger's history stays immutable within a workspace.** No service can change or delete a single entry, and the
triggers against that still exist. The only possible deletion is that of a complete, retired demo workspace, whose
debits and credits are balanced. It never touches any other one. This is a deliberate exception for virtual money.
A real ledger would have to archive its records instead.

## Alternatives considered

### Keep everything

It is the simplest and strictest rule. With 10 visitors at a time, one busy day could add some hundreds of
workspaces, and a small server would run out of disk space.

### Archive before removing

Nobody will ever ask for the sample payments of an anonymous visitor, and an archive has to be deleted at some time
as well.

### One schema or database for each visitor

Removing one would be a single `DROP`. ADR 026 explains why it was not chosen: connection pools, migrations and
consumers for each of them.

### Remove the records when the visit ends

A payment that is still being processed would lose its ledger entries or its outbox in the middle.

## Consequences

- At most 60 workspaces exist at a time, including those that have ended. A new visitor is refused when this limit is
  reached, so the size of the databases has an upper bound.
- `purged_workspaces` grows by one row of about 60 bytes for each visit in every database.
- A workspace with a payment in manual review counts as unfinished only while automatic work remains. Held and
  unresolved demo payments do not keep a workspace alive.
- Kafka keeps the events of a removed workspace until their normal retention ends.
- If a service is down for a long time, ended workspaces wait for it. New visitors may then be refused, but nothing
  is lost and nobody gains access.
