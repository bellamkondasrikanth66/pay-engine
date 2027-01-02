# GitHub Actions

| Workflow                                                        | Starts                                     | What it does |
| --------------------------------------------------------------- | ------------------------------------------ | ------------ |
| [CI](../../.github/workflows/ci.yml)                            | `main`, branches `ci/...`, pull requests   | Scripts and settings, backend with coverage, frontend, browser tests in Chromium and Firefox, browser tests with real services |
| [Security](../../.github/workflows/security.yml)                | The same, and every Monday                 | [Code, libraries, Dockerfiles, secrets](security-scanning.md) |
| [Containers](../../.github/workflows/containers.yml)            | The same, if something for the containers changed | Images for two processors, and complete deployments on both |
| [Release](../../.github/workflows/release.yml)                  | A tag `v1.2.0`, or by hand to try it out   | [Builds and examines](release-management.md), and [publishes](release-management.md#publishing) from a tag |
| [Deploy](../../.github/workflows/deploy.yml)                    | Only by hand                               | [Checks a release](release-management.md#deployment-from-github). Not connected to the server, and never used |

If only documentation has changed, CI leaves out the long tests and Containers does not start. A release needs all
three for its exact commit. They can be started by hand for it.

## What stops a change

Each workflow ends with one job, such as `CI result`. It fails if any part failed, and also if a part is missing
unexpectedly. A failure shows the first failed test and its reason directly on the page of the run, without a search
in the log. That text leaves out what looks like a secret.

**The coverage is measured and only shown.** There is no limit, because a limit leads to tests for the number.

Branch protection is not switched on. It would be a setting of the repository: require `CI result`, `Security result` and,
for changes of containers, `Containers result`.

## Rights

Anybody can send a pull request with code of their own, which then runs here. So:

- **No workflow knows a secret.** There is none in the repository.
- Each one starts without any right. Nearly every job may only read the code. The exceptions are the search in the code,
  which stores its findings, and [the job that publishes](release-management.md#publishing).
- `pull_request_target`, which would give strangers' code the rights of `main`, is not used. Neither are computers of our own.
- Actions of others are named by commit and not by version, because a version can be moved.
  [Dependabot](security-scanning.md#updates) suggests newer ones.
- `actionlint` and `zizmor` examine the workflows for such mistakes, and
  [tests](../../infrastructure/operations/tests/test_rules.py) make sure that publishing stays limited to one job.
- Text from outside, such as the name of a branch, reaches a script only as a variable, never as part of the command.

## Duration and costs

Measured on January 1, 2027, Backend for the commit `093e5df` and everything else for `80e99dd`:

| Job                                          | Time        |
| -------------------------------------------- | ----------: |
| Backend, 2,006 tests                         | 13.0 min    |
| Browser tests with real services             | 6.2 min     |
| Browser tests, Chromium and Firefox          | 3.5 and 4.6 min |
| Frontend, 490 tests                          | 1.1 min     |
| Scenarios of the containers, x86 and ARM     | 11.1 and 11.9 min |
| Releases and restoration, x86 and ARM        | 19.2 and 17.0 min |
| Code analysis, Java                          | 4.4 min     |

GitHub does not charge for its standard computers while the repository is public. **If it becomes private,** minutes and
storage are limited, and Containers should then run only before a release. Results are kept for 3 to 7 days to
use little storage. A newer push to the same branch ends the older run, except on `main`.

## Differences to a computer at home

- Linux and x86 instead of macOS and ARM. Scroll bars need space there, which one browser test did not expect.
- Programs start slower, but 16 GB of memory allow tests side by side that a laptop cannot do.
- Maven Central sometimes refuses many questions at once. So libraries are loaded once and then searched without it.
