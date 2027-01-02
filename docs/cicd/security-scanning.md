# Security scanning

| Search                       | Tool                    | In what                                                             | When                          |
| ---------------------------- | ----------------------- | ------------------------------------------------------------------- | ----------------------------- |
| Known vulnerabilities        | Trivy                   | Libraries of Maven and npm                                          | Every change, every Monday    |
| Mistakes in Dockerfiles      | Trivy                   | `infrastructure/docker`                                             | Every change, every Monday    |
| Known vulnerabilities in images | Trivy                | All images for both processors, and the images of the monitoring    | Changes of containers, and each release |
| Dangerous code               | CodeQL                  | Java, TypeScript, Python and the workflows                          | Every change, every Monday    |
| Committed secrets            | gitleaks                | The whole history, not only the current files                       | Every change, every Monday    |
| New libraries                | Dependency review       | Pull requests                                                       | [Switched off](#switching-more-on) |
| Dangerous workflows          | zizmor, actionlint      | `.github`                                                           | Every change                  |

## What stops a change

- A vulnerability or mistake that is **high or critical and has a correction**. Without a correction, nothing could be
  done here, so it is only shown.
- A finding of CodeQL with a severity of 7.0 or more.
- Any secret.

This includes Kafka, PostgreSQL and Redis, which are built here [with corrections](../adr/046-corrected-images-of-others.md).
The images of the monitoring are searched as well, but do not stop anything, because most of their findings can only be
corrected by their publishers. Each high one is explained in [Remaining findings](remaining-findings.md).

Trivy 0.77.0, gitleaks 8.30.1, zizmor 1.34.0, actionlint 1.7.12 and ShellCheck 0.12.0 are downloaded in this version and
[compared with a checksum](../../scripts/ci/install-tools.sh). CodeQL comes with the action 4.39.7. Trivy loads its list of
vulnerabilities anew each time, without an account; if that is not possible, the search fails instead of finding nothing. Before gitleaks searches the history, a
[test](../../scripts/ci/test-secret-scan.sh) creates random secrets in a temporary folder and proves that it finds each
kind. Otherwise, a search that finds nothing could simply be broken.

## Exceptions

An exception needs the exact component, the number of the finding, a reason, and a day at most half a year later when it
counts again. [`scan_report.py`](../../scripts/ci/scan_report.py) refuses one without them.

| File                                                     | For     | Now           |
| -------------------------------------------------------- | ------- | ------------- |
| [`.trivyignore.yaml`](../../.trivyignore.yaml)           | Trivy   | None          |
| [`.codeql-accepted.yaml`](../../.codeql-accepted.yaml)   | CodeQL  | Three, until June 30, 2027 |

- Two concern the class that checks the secrets between services. CodeQL misses a protection against CSRF there, but
  services know no cookies. And it notices that a header decides about access, but this header can only take access away.
- One concerns the file with the time of the last backup, which everybody may read. A container with another user shows it to
  Prometheus, and the folder around it keeps everybody else out.

## What was found and corrected

| Finding                                                              | Correction                                         |
| -------------------------------------------------------------------- | -------------------------------------------------- |
| `lz4-java` and `snappy-java` of the Kafka client, high               | Newer versions, fixed in [`pom.xml`](../../pom.xml) until Kafka uses them itself |
| 34 corrected vulnerabilities in the packages of our images, 4 of them critical in Nginx | The images install Alpine's corrected packages, because the published base images were weeks behind |
| 2 critical and 68 high in the images of Kafka, PostgreSQL and Redis   | [Images of our own](../adr/046-corrected-images-of-others.md), based on the official ones |
| Regular expression that missed `<SCRIPT>`, in a build script         | Ignores upper and lower case                       |
| Calculation with a number from outside that could overflow           | Compares in a way that cannot                      |
| SQL put together from text, in two tests                             | Prepared statements and fixed text                 |

## Updates

Dependabot suggests updates once a month, in groups. A new version waits for a week first,
because a manipulated one is usually discovered within days. **Nothing is merged automatically.** New main
versions are not suggested, because they need a decision.

For each suggestion:

1. Read the release notes, not only the list of versions.
2. All three workflows have to pass. Containers also tries the update in a real deployment.
3. Merge one group at a time, so a later problem has one possible cause.
4. PostgreSQL, Kafka and Redis: create a [backup](../deployment/backup-and-restore.md) before the release. A new **main**
   version of PostgreSQL cannot read the old files and needs a plan of its own.

Images are different: they get Alpine's corrections with every build. So a new release, even without any change of
the code, is the update.

## Switching more on

The setting "Dependency graph" of this repository is off, which the first pull requests have shown: GitHub refused the
dependency review. Only the owner can change it, in the settings under "Advanced Security". It costs nothing for a public
repository, and then

- the variable `DEPENDENCY_REVIEW` with the value `enabled` switches the dependency review on,
- "Dependabot security updates" can suggest a correction as soon as a vulnerability is known, and not once a month.

Until then, nothing is unprotected: Trivy searches all libraries in every pull request and every Monday.

## What the searches do not find

They know published vulnerabilities and known patterns. They do not know whether a payment is right, and they do not
replace [a review by a person](../deployment/security-hardening.md#nobody-else-has-looked-at-this).
