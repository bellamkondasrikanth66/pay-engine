# ADR 043: A rollback never touches the databases

- **Status:** Accepted
- **Date:** 2027-01-01

## Context

If a new version fails, the old one should return, quickly and without a discussion. But the new one may have changed
tables, and visitors may have paid in the meantime. "Restore the backup from before" would then delete payments, silently.

## Decision

- **Programs go back, tables do not.** No program undoes a migration or restores a backup because of a failed
  deployment.
- **Each release says which older programs understand its tables** (`oldestCompatible`). A person decides that when writing the
  migration, and the decision is part of the change.
- **The return is automatic only if this is certain.** Otherwise the application stays stopped, and a person decides. A
  payment system that is not available is better than one that writes something wrong.
- **Changes that older programs would not survive are divided into two releases.**
- **Before every migration, there is a backup.** It is for the case that the tables themselves are damaged, and not for a
  rollback.

## Alternatives considered

- **Undo scripts of Flyway:** rarely tested, and a deleted column cannot return its content.
- **Trying it out:** an older program that starts is no proof. It could fail with the first refund.
- **Assuming that new tables always fit:** true for all migrations so far, until one day it is not.

## Consequences

- A wrong number in [`database-compatibility.json`](../../infrastructure/release/database-compatibility.json) would allow a
  dangerous return. A test checks only the version, and nobody can check the judgement automatically.
- Every release so far could be replaced by the one before, in about a minute.
