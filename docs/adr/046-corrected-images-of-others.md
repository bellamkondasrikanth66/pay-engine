# ADR 046: Corrected images of Kafka, PostgreSQL and Redis

- **Status:** Accepted
- **Date:** 2027-01-01

## Context

The official images of Kafka, PostgreSQL and Redis had 2 critical and 68 high vulnerabilities with a correction. Each
was the newest image of its version, so waiting was the only alternative:

- **CVE-2026-111497**, critical, in Kafka's image: Brotli 1.2.0 can write outside its memory. Brotli 1.2.1 corrects it, and
  Alpine has had the package since. The library is there only because of fonts, and the broker never loads it.
- **CVE-2025-68121**, critical, in the image of PostgreSQL: `gosu` was compiled with Go 1.24.6, whose TLS can resume a
  session that it should refuse. No function of it is in `gosu`. Its authors therefore do not compile it again, so no newer image
  will ever correct this.

## Decision

Three short Dockerfiles in [`infrastructure/docker`](../../infrastructure/docker) start from the official images, by
digest, and change only what is needed:

| Image        | Change                                                                                                |
| ------------ | ----------------------------------------------------------------------------------------------------- |
| All three    | Current packages of Alpine                                                                            |
| `kafka`      | `lz4-java` 1.11.4 and `snappy-java` 1.1.10.9 from Maven Central, compared with a checksum. No fonts, and so no Brotli |
| `postgres`   | No `gosu`. It is only needed to change from root to the user `postgres`, which is now the user from the beginning |

- **They are part of a release** like the services: built for both processors, scanned, named by digest. A vulnerability
  with a correction stops a build here too.
- **PostgreSQL has lost its five capabilities,** because nothing starts as root any more.
- **Development keeps the official images.** They listen on this computer only, and replacing them would restart the
  databases of development.

## Alternatives considered

- **Waiting for the official images:** pointless for `gosu`, and weeks for the others.
- **Accepting the findings:** neither critical one can be used here. But that has to be proven again with each version,
  and the corrections are small.
- **Images of other publishers,** such as hardened ones: other paths, users and start scripts, and some need a contract.
- **Compiling Kafka or PostgreSQL ourselves:** far more to maintain than a few changed files.
- **The same for the monitoring:** most of its findings are inside Go programs, which only their publishers can compile. See
  [Remaining findings](../cicd/remaining-findings.md).

## Consequences

- A newer Kafka brings other libraries. The build then fails at `rm`, and somebody has to look whether the change is still needed.
- Kafka's precomputed class archives do not fit to other libraries, so they are removed. Kafka starts about 2 seconds later and
  says once in its log that an archive is missing.
- Each release replaces the containers of PostgreSQL, Kafka and Redis as well. Data stays in the volumes.
- Existing volumes work in both directions, as the [tests](../deployment/testing.md#corrected-images) show.
