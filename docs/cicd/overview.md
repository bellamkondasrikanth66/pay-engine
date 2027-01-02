# CI/CD

Every change is built and tested on computers of GitHub. From a tag, the same scripts make and publish a release. The first one,
`1.0.0-rc.1`, was published on January 2, 2027. **Nothing is deployed by itself:** a person does that on the server.

| Page                                         | Content                                                      |
| -------------------------------------------- | ------------------------------------------------------------ |
| [GitHub Actions](github-actions.md)          | The workflows, their rights, and what they cost              |
| [Security scanning](security-scanning.md)    | What is searched, what stops a change, exceptions and updates |
| [Remaining findings](remaining-findings.md)  | Known vulnerabilities that are not corrected yet, and why     |
| [Container images](container-images.md)      | Both kinds of processors, tags, contents and the registry    |
| [Release management](release-management.md)  | Versions, the manifest, publishing and deployment            |

On the server: [architecture](../deployment/server-architecture.md), [deployment](../deployment/deployment.md),
[rollback](../deployment/rollback.md), [backups](../deployment/backup-and-restore.md).

```mermaid
flowchart LR
    DEV["Push or<br/>pull request"] --> CI["CI<br/>tests, coverage"]
    DEV --> SEC["Security<br/>code, libraries, secrets"]
    DEV --> CON["Containers<br/>images, real deployments"]
    CI & SEC & CON --> MAIN["main"]
    MAIN -->|"a person sets the tag v1.2.0"| REL["Release<br/>asks for the three results,<br/>builds and examines"]
    REL -->|"only if switched on,<br/>and a person agrees"| PUB[("Registry and<br/>draft release")]
    PUB -->|"a person runs release.sh"| DEP["Server"]
```

## The life of a release

```mermaid
stateDiagram-v2
    [*] --> Built: tag on main, all workflows passed
    Built --> Refused: a serious vulnerability, or a build fails
    Built --> Published: a person agrees
    Published --> Prepared: release.sh prepare on the server
    Prepared --> Running: release.sh deploy
    Running --> Previous: a newer release runs
    Previous --> Running: rollback, if the tables fit
    Prepared --> Failed: not healthy
    Failed --> Previous: the earlier release runs again
```

## Two ways to the same result

Each workflow only calls scripts of the repository. So everything except the signature can be done on your own computer:

| On GitHub                     | Here                                                                   |
| ----------------------------- | ---------------------------------------------------------------------- |
| CI, backend                   | `./mvnw clean verify`                                                  |
| CI, frontend                  | `npm run lint`, `typecheck`, `test`, `build` and `e2e` in `frontend/`  |
| Containers                    | `./scripts/test-deployment.sh scenarios`, `releases`, `monitoring`, `browser` |
| Release                       | `./scripts/release.sh build`, with a registry on this computer         |

Decision: [ADR 041](../adr/041-github-actions-without-trust.md).
