# Deploying a release

```bash
./scripts/release.sh validate payengine-1.2.0.tar.gz   # complete and unchanged?
./scripts/release.sh prepare payengine-1.2.0.tar.gz    # keeps the files, downloads the images
./scripts/release.sh deploy 1.2.0 --dry-run            # all checks, nothing is changed
./scripts/release.sh deploy 1.2.0                      # about a minute without the application
./scripts/release.sh status
./scripts/release.sh history
```

`DEPLOY_HOME` names the folder of the deployment. On a server without the repository, unpack the bundle once into a new
folder. Its `files/scripts/release.sh` is the same program. [How a release is made](../cicd/release-management.md) is a
page of its own.

The first `prepare` of a new deployment tells you to run `init`, which creates settings and secrets. Look at
`PUBLIC_ORIGIN`, `RELEASE_REGISTRY` and the ports, and prepare again.

## What happens

```mermaid
flowchart TB
    L["Lock: only one at a time"] --> C["Checks<br/>settings, secrets, processor, space,<br/>databases, digest and label of each image"]
    C -->|"a check fails"| X["Refused. Nothing was changed"]
    C --> S["Stop web, gateway and services<br/>PostgreSQL, Kafka and Redis stay"]
    S --> B{"Will tables change?"}
    B -->|yes| BK["Backup of all databases"] --> N
    B -->|no| N["Start the new version<br/>Flyway changes the tables"]
    N --> H["Wait until everything is healthy"]
    H --> V["43 checks of ports, paths and versions"]
    V --> T["Smoke test: a demo, a payment, a refund"]
    T --> OK["Recorded as succeeded"]
    H & V & T -->|"fails"| R["Return to the earlier release,<br/>if the databases allow it"]
```

- **There is an interruption,** because 8 GB are not enough for two complete applications. Everything that can be refused is
  refused before it begins.
- Requests that are being processed are finished first. A payment that is not finished continues in the new version.
- **Redis is replaced as well, so visitors start a new demo.**
- The smoke test uses a demo like a visitor. It ends its demo, which disappears after an hour. If all places are taken,
  the test is left out and the history says so.
- Monitoring that was running continues, in the version of the new release.

| Exit code | Meaning                                                                                |
| --------- | -------------------------------------------------------------------------------------- |
| 0         | The release runs                                                                       |
| 1         | Refused without a change, or failed and the earlier release runs again                 |
| 2         | Failed, and there was [no safe way back](rollback.md#when-an-automatic-return-is-refused). The application is stopped |

Without an earlier release, a failed first one is stopped, with exit code 1.

## Who can decide what is deployed

- A version has to look like `1.2.0` or `1.2.0-rc.1`. `latest` is refused.
- Images come only from `RELEASE_REGISTRY`, and only by digest. A changed tag has no effect.
- The label in each image must name the same version and commit as the manifest. So nobody can mix two releases.
- Each file of the bundle is listed with its checksum. Others are refused, as are paths that lead out of the folder.
- Nothing from a manifest is ever executed or becomes part of a command.
- A version that was prepared cannot change. Another bundle with the same number is refused.

**The bundle has no signature that the server checks.** Whoever can replace both the bundle and the images can deploy
something else. The bundle of a published release has an [attestation](../cicd/release-management.md#proof-of-origin), which
can be checked by hand.

Decision: [ADR 042](../adr/042-releases-with-a-manifest.md).
