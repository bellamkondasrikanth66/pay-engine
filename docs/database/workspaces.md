# Workspaces in the databases

Each of the six databases separates the records of [workspaces](../architecture/demo-workspaces.md) in the same way.
[ADR 026](../adr/026-shared-services-with-separate-workspaces.md) explains why.

## Common to all databases

| Object                       | Purpose                                                                                    |
| ---------------------------- | ------------------------------------------------------------------------------------------ |
| `workspaces`                 | The workspaces that may hold records, and since when one is retired                        |
| `purged_workspaces`          | The IDs of removed ones. They are never used again                                         |
| `workspace_id`, in each table with records | Where a record belongs. It is set from the connection and never changes      |
| Setting `payengine.workspace` | Which workspace a connection may use                                                      |
| `purge_workspace(id)`        | The only way to delete a workspace                                                         |

| Value of the setting      | Reads and updates         | Inserts                 | Used by                                        |
| ------------------------- | ------------------------- | ----------------------- | ---------------------------------------------- |
| An ID                     | This workspace            | This workspace          | Every request, and a worker with one piece of work |
| `ALL`                     | All workspaces            | Nothing                 | Workers that look for work, and people with `psql` |
| Missing or empty          | Nothing                   | Nothing                 | Mistakes                                       |

The service sets it whenever it takes a connection from its pool, so nothing remains from the previous use.

Three policies on every table enforce this, and `FORCE ROW LEVEL SECURITY` applies them to the owner of the table as
well. Only a superuser is exempt, and no service uses one. In each service, a test looks for tables without these
policies.

## Existing records

The migration `separate_workspaces` gives every existing record to the development workspace,
`00000000-0000-0000-0000-00000000de00`. No row is rewritten and no amount changes, because PostgreSQL can add a column
with a constant value without touching the rows. A constraint keeps this workspace from ever being retired, and
therefore from being removed.

## Removal

`purge_workspace` returns `false` and does nothing if

- the workspace is not a demo workspace or is not retired, or
- work is unfinished: open wallet requests, payments or refunds that will be retried, events that are not published yet,
  an unfinished simulation, or an active reconciliation run.

Otherwise it deletes all records of the workspace in one transaction and remembers the ID. The triggers that protect
the ledger, histories and audit records make an exception only for this function. Outside of it, they refuse to delete a
single record, also in a retired workspace. A later record for this ID fails at a foreign key.

A visitor who used the [Simulation Lab](../architecture/simulation-lab.md#isolation) has a second workspace, the lab.
The account service retires and removes it together with the first one.

## Look into a database

Without a workspace, `psql` shows empty tables. Name one, or use `ALL`:

```bash
docker compose exec postgres sh -c 'PGOPTIONS="-c payengine.workspace=ALL" psql -U "$PAYMENT_DB_USER" -d "$PAYMENT_DB_NAME" -c "SELECT workspace_id, status, count(*) FROM payments GROUP BY 1, 2 ORDER BY 1, 2"'
```

The demo workspaces themselves belong to nobody and are always visible:

```bash
docker compose exec postgres sh -c 'psql -U "$ACCOUNT_DB_USER" -d "$ACCOUNT_DB_NAME" -c "SELECT id, status, stage, expires_at, last_error FROM demo_workspaces ORDER BY created_at"'
```

## Add a table

A new table with records needs what the procedure in the migration does for the others: the column with its default and
foreign key, an index, the trigger, `ENABLE` and `FORCE ROW LEVEL SECURITY`, the three policies, and a line in
`purge_workspace`. `V6` of the account service shows it for the tables of the simulations. If a column
or policy is missing, `WorkspaceSeparationIT` fails.
