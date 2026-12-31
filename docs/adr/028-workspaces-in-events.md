# ADR 028: Workspaces in events

- **Status:** Accepted
- **Date:** 2026-12-31

## Context

The outbox, Kafka and the consumers work in the background, without a request that says which workspace is meant.
Kafka keeps events for seven days, and dead letters for thirty. A visitor stays for two hours at most. An event can
therefore arrive after its visitor has reset the demo or left, or after the records were removed.

## Decision

- **Every event names its workspace.** Version 2 of both contracts adds the required field `workspaceId`. The outbox
  takes it from the stored row, not from whatever the publisher works on.
- **The version is new, the topics are not.** A consumer that ignored the field would mix up two visitors, so it
  has to refuse what it does not understand. Events of version 1 are still accepted. They belong to the
  development workspace, because no other one existed.
- **Retired is not removed.** When a visitor leaves or resets the demo, the workspace is only retired. Its events are
  processed to the end, which keeps the ledger, the payments and the copies in reconciliation consistent.
- **Removed is final.** Once all records are gone, late events are skipped and counted. The consumer recognises them
  by the ID in `purged_workspaces`.
- **Unknown is an error.** Such an event goes to the dead-letter topic with the reason `UNKNOWN_WORKSPACE`, and
  can be replayed after the cause is fixed. It is never given to another workspace.
- **An ID is used once.** A reset creates a new workspace. An event from before can therefore never reach the new
  one.

If a workspace is removed while one of its events is being processed, a foreign key makes the attempt fail. The next
attempt finds the workspace removed.

## Alternatives considered

- **A topic for each workspace.** The broker keeps files and threads for every partition, and consumers would have
  to discover topics. Ten visitors a day would leave hundreds behind.
- **The workspace as a header or as part of the key.** A header is lost easily when a dead letter is replayed by
  hand, and the schema cannot demand it. The key decides about the order and stays the aggregate.
- **Find the workspace through the payment ID.** The consumer would need the payment service for every event, or a
  second table that may not know the payment yet.
- **Drop events of retired workspaces.** Reconciliation would then report differences that do not exist.

## Consequences

- All consumers have to be updated before a producer sends version 2.
- The IDs of removed workspaces are kept for good, one short row each.
- One very active visitor can delay the events of the others, because they share partitions. The limits of each
  workspace keep this small.
