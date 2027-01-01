# ADR 040: Secrets as files, and restrictions that nobody can switch off

- **Status:** Accepted
- **Date:** 2027-01-01

## Context

PayEngine needs more than 20 passwords and tokens. In development, they are in one `.env` file. As environment
variables of containers, everybody with access to Docker reads them with `docker inspect`, and child processes and error
reports get copies. Some settings also make development easy and would be dangerous elsewhere, above all
`LOCAL_DEVELOPMENT_ACCESS`.

## Decision

- **Each secret is a file,** created with random values by `./scripts/deploy-local.sh init` in a folder that only its
  owner can open. Running it again creates only what is missing.
- **Docker mounts each file only where it is needed.** The payment service cannot read the password of the ledger's
  database.
- **No code was changed for this.** Spring Boot reads a folder of files as settings (`configtree:`). PostgreSQL and
  Grafana accept files too. For Redis and the script that creates the databases, a
  [small script](../../infrastructure/deploy/with-secrets.sh) reads them at the start.
- **Settings and secrets are separate.** The settings contain nothing private and can be shown to others.
- **What opens something is written into the Compose file as a fixed value.** It is no setting. If somebody adds it to
  the settings, `check` refuses it, because a line without any effect would be misleading.
- **The script gives Docker only its own settings.** Otherwise a variable of the shell would win, and it might come
  from development.
- **`check` runs before every start.** It refuses missing, short, simple or repeated values and those that development
  uses, and it never prints one.

## Alternatives considered

### An environment file, as in development

One file is simpler. All secrets would then be visible in `docker inspect`, and every container could easily get all.

### Docker Swarm secrets, or Vault

Swarm encrypts secrets while they are stored, but would change how everything is started. Vault is another service
that has to run, be unlocked and be backed up. Both are too much for one computer.

### A secret store of a cloud

Sensible on a server of that provider, and a later step. It can write the same files, so the containers stay as they are.

## Consequences

- The files are **not encrypted**. Whoever is administrator, can use Docker or copies the disk can read them.
- A program that takes over a container can read the secrets of that container, and no others.
- Nobody replaces secrets regularly. A database password has to be changed in PostgreSQL as well, see
  [Configuration](../deployment/configuration.md#replacing-a-secret).
- Whoever loses the folder cannot open the databases with the services any more. It belongs into a backup, separate from
  that of the data.
