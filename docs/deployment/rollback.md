# Returning to an older release

```bash
./scripts/release.sh rollback --dry-run   # to the previous release: is it possible?
./scripts/release.sh rollback
./scripts/release.sh rollback 1.1.0       # to a certain one that has worked here before
```

A rollback does the same as [a deployment](deployment.md#what-happens), with the same checks and interruption.

**It replaces programs, and never the databases.** A container goes back in a second. The tables stay as the newer
release left them, with every payment that was made since.

| What should go back | How                                                                                        | Loses               |
| ------------------- | ------------------------------------------------------------------------------------------ | ------------------- |
| The application     | `rollback`, in about a minute                                                              | Sessions            |
| The configuration   | Change `settings.env` by hand, then `deploy` the same version. A copy of the file before each change helps. A rollback does not touch it: settings of the newer release may stay | Sessions |
| The data            | [A backup](backup-and-restore.md#restoring), into a new deployment, and only by a decision | Everything since it |

## Which tables does a program understand?

Each release says so for each database, in
[`database-compatibility.json`](../../infrastructure/release/database-compatibility.json):

```json
"payment_db": {"version": 13, "oldestCompatible": 12}
```

*The tables have version 13, and programs that were made for version 12 can work with them.* Another test checks that
`version` is the newest migration. Whoever adds a migration decides about `oldestCompatible`:

| Migration                                                          | Older programs         | `oldestCompatible` |
| ------------------------------------------------------------------ | ---------------------- | ------------------ |
| A new table, a new column that may be empty or has a default, a new index | Do not notice it | Stays              |
| A column or table is renamed or deleted, a new rule that older programs break, another meaning | Fail, or write something wrong | The new version |

So a risky change needs two releases: the first one adds the new column and writes both, the second one removes the old
column. Between them, there is always a way back.

Flyway accepts tables that are newer than the program, so the older release starts. It never undoes a migration.

## When an automatic return is refused

Exit code 2, or `works only with releases for version ...`. The application is stopped, the databases are complete, and
nobody has deleted anything. In this order:

1. **Look for the reason** in the output and with `./scripts/deploy-local.sh logs <service>`. A wrong setting is
   repaired in `settings.env`. Then `deploy` the same version again.
2. **Go forward.** Repair the program and make a new release with the same or newer tables. This loses nothing and is
   nearly always right.
3. **Only if the tables themselves are wrong:** the backup from just before the migration is in `backups/`, and its name
   ends with `-before-<version>`. [Restore it](backup-and-restore.md#restoring) into a **new** deployment with the older
   release, and compare. Everything that visitors did since then is missing there.

The third step is a decision about money, so no program makes it. With real money, the missing payments would have to
be entered again, from the payments that the stopped deployment still has.

Decision: [ADR 043](../adr/043-rollback-without-changing-databases.md).
