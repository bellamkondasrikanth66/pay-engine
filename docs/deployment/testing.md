# Testing the containers

```bash
./scripts/test-deployment.sh configuration   # starts nothing, about a minute
./scripts/test-deployment.sh scenarios       # about 15 minutes with the first build
./scripts/test-deployment.sh monitoring      # about 7 minutes
./scripts/test-deployment.sh browser         # about 3 minutes
./scripts/test-deployment.sh releases        # about 15 to 20 minutes
./scripts/test-deployment.sh delete          # deletes the test deployment
```

The tests need Docker, `python3`, and for `browser` also Node.js with `npm ci` in `frontend/`. Docker needs about 3 GB
of free memory, so stop the development containers or another deployment first if it has less.

## Nothing else is touched

The tests make a deployment of their own: the project `payengine-deploy-test` with its own settings and secrets in
`.deploy-test/`, and its own ports, networks and volumes. The programs that stop or break something refuse every project
whose name does not end with `-test`. None of them knows an address of the development environment.

Only the limits for the number of demos are higher than usual, because all tests come from one address and some
visitors never leave.

## Configuration

Settings, Compose files, Git and the content of a build, without starting a container of PayEngine:

- All expected containers exist. Only `web` has a port, and only on `127.0.0.1`.
- Each container is in exactly the expected [networks](networking.md), has no capability, and no Docker socket.
- Each one gets only its own secrets. None is a variable, an argument of a build or visible in the configuration.
- Nothing for development is switched on. Variables of the shell change nothing.
- `init` creates random secrets, keeps them when it runs again, and adds only what is missing.
- `check` refuses [unsafe settings](configuration.md#secrets) and never prints a secret.
- Private files reach neither Git nor an image.

## Scenarios

Measured on January 1, 2027 with a fresh clone, new images and empty volumes, on the computer that is described in
[Resources](resources.md).

| Scenario                       | Result                                                                                       |
| ------------------------------ | -------------------------------------------------------------------------------------------- |
| A. Clean installation          | Passed. Everything healthy 53 s after `start`, without a manual step                         |
| B. Demo workspace              | Passed. 5 customers, 7 accounts and $25,000 after 3.6 s, or 11.3 s for the first visitor after a start |
| C. Payment                     | Passed. One transfer with two entries, two notifications, and verified as `MATCHED` after 120 s |
| D. Idempotency                 | Passed. Ten identical requests at the same time: one got 201, nine got 202, and the money moved once. The same key with another amount got 409 |
| E. Fraud                       | Passed. One payment allowed, one held, one blocked. Only the allowed one reached the ledger  |
| F. Refund                      | Passed. Two requests, one reversal                                                           |
| G. Simulation Lab              | Passed. All ten simulations, and the databases contain exactly what they claim               |
| H. Isolation                   | Passed. Two visitors see nothing of each other, and leaving ends the access                  |
| I. Payment service is killed   | Passed. Visitors got 502. All four unfinished payments completed 36 s later, each one once. Docker restarted a process that ended by itself |
| J. Kafka is stopped            | Passed. Payments went on, 9 events waited and arrived 0.7 s after Kafka was ready. Each notification exists once |
| K. Redis is stopped            | Passed. Requests got 503. Afterwards the old session was gone, and a new demo worked         |
| L. PostgreSQL is restarted     | Passed, after a [wrong expectation](#what-the-tests-have-found) of the test was corrected. A payment during the outage got 504, and the same request worked 1.8 s after PostgreSQL. The money moved once |
| M. Everything is restarted     | Passed. `stop` took 6 s and `start` 43 s. Every record was identical, and no migration ran again |
| N. Monitoring                  | Passed. Seven services visible, six dashboards without a broken query. The alert for a stopped service fired after 78 s and ended by itself |
| O. Security                    | Passed. 43 checks of health, ports and paths without a problem. No container runs as `root` or reaches a network that it does not need, Docker shows none of the real secrets, and a container with an unsafe setting does not start |
| P. Finances                    | Passed after each failure. Debits equal credits, no finding, and nothing was corrected       |

The browser tests of `browser` passed as well, 4 of 4, in Chromium. Full monitoring was tested separately: one
payment had a trace through five services, and all seven wrote log entries.

An answer of 502 or 504 does **not** mean that a payment did not happen. Scenarios I and L show it: some of these payments
completed later. Repeating the request [with the same key](../adr/008-payment-idempotency.md) is always safe.

After each failure, [`performance/finances.py`](../../performance/finances.py) reads all databases, as it does
[after the load tests](../performance/financial-verification.md): debits equal credits, no balance is negative, funding
equals liabilities, every completed payment has exactly one identical transfer, every refund exactly one reversal,
nothing crosses a workspace, and no event is waiting. It never corrects anything.

## Releases and backups

`releases` builds a first release, sends it to a registry on this computer, and then does what could happen in a year: an
update with a migration, a rollback, a version that never becomes healthy, one whose tables have no way back, a backup while
visitors pay, and a restoration into another deployment.

Measured on January 1, 2027 on computers of GitHub with 4 processors and 16 GB, for the commit `80e99dd`. The databases
were small: 5,017 rows and 0.7 MB in the backup.

| What                                                            | x86       | ARM      |
| --------------------------------------------------------------- | --------: | -------: |
| First deployment of a release                                   | 70.1 s    | 60.9 s   |
| Update with a migration, without the application for            | 67 s      | 57 s     |
| Rollback, without the application for                           | 64 s      | 56 s     |
| A release that never becomes healthy, until the old one works again | 105.7 s | 90.9 s  |
| Backup while a visitor pays                                     | 3.6 s     | 2.5 s    |
| of which requests waited                                        | 1.8 s     | 1.4 s    |
| Test of the backup in a temporary database                      | 4.5 s     | 3.6 s    |
| Restoration of all six databases                                | 3.4 s     | 2.7 s    |
| From the begin of the restoration until the application answered | 73 s     | 61 s     |

- **The money was right after every step.** At the end, debits and credits were both 325,706.28, and each of 76 completed
  or refunded payments had one transfer.
- **The restored deployment continued the work.** It contained the three payments from before the backup, and none of the nine
  from after it. 411 events were sent again, and no notification existed twice.
- **A rollback across tables that the older release cannot read was refused,** and the newer release went on.
- **400 requests at once from one visitor:** 257 were answered and the others refused. Another visitor paid after 0.2 s.

## Corrected images

The [corrected images](../adr/046-corrected-images-of-others.md) of Kafka, PostgreSQL and Redis were first tried alone, with
temporary volumes, and then in a copy of an existing deployment:

| What                                                                    | Result                                          |
| ----------------------------------------------------------------------- | ----------------------------------------------- |
| PostgreSQL with an empty volume, without root and without capabilities  | Databases created, data still there after a restart |
| PostgreSQL with a volume of the official image, and the other way round | All rows readable and writable                  |
| Kafka compresses with Snappy, LZ4, Zstandard and gzip                   | 400 of 400 events read for each, half of them written by the official image |
| Update of a deployment with 90 ledger entries and 165 events            | No record changed, no event lost, 43 checks without a problem |
| PostgreSQL and Kafka killed at the same moment                          | Healthy after 16 s. No record changed, and new payments arrived everywhere |
| Backup of the updated deployment, restored in a temporary database      | 2,710 rows identical, money right               |
| Back to the older version, and the update once more                     | No record changed, new payments in both versions |

**Going back needs the old `settings.env`.** An older version refuses settings that it does not know. Keep a copy before `init`.

## On GitHub

The [workflow Containers](../../.github/workflows/containers.yml) runs `scenarios` and `releases` on a computer with x86 and on
one with ARM, and `monitoring` and `browser` on x86. The scenarios A to M, O and P passed on both, and N on x86. Each run
[shows its measurements](https://github.com/bellamkondasrikanth66/pay-engine/actions/workflows/containers.yml) without a
search in the log.

These computers are busier than a laptop while several containers start. That made some of the problems below visible.

## What is not tested

- A public address, a certificate that browsers know, or a real server. Linux itself is tested on GitHub.
- A migration of real size. Those of the tests change an empty column.
- Days of operation, a disk that is really full, or an attack with many requests.

## What the tests have found

- **The first visitor after a start could be refused.** Java needed longer than half a second to load the code for Redis
  while the computer was busy. Nothing was lost, but "ready" was not true. The gateway now
  [asks once before](../architecture/distributed-rate-limiting.md#without-redis) it reports that it is ready.
- **The memory limit was too tight.** With a completely filled heap, a service would have exceeded 384 MB. It is 448 MB now.
- **Deleting a deployment left empty volumes behind,** which the images of Kafka and PostgreSQL create without a name.
- **One expectation was wrong.** The test for PostgreSQL assumed that a payment with 504 had not happened. It may still
  complete, which is exactly what `UNKNOWN` says. The test now repeats it with the same key and expects one transfer.
- **A start directly after a backup could be refused.** Docker calls a container unhealthy while it is paused, and until its
  next check afterwards. The backup now waits until every service is healthy again.
- **The images contained known vulnerabilities** that Alpine had already corrected, four of them critical in the web server.
  The builds now [install the corrected packages](../cicd/container-images.md).
- **The commands for a restoration were incomplete.** A new deployment needs its secrets first. The restoration refused to
  begin, and the description now contains the step.
- **Two tests of the gateway were unreliable.** They read a log entry and a metric that are written just after the answer, and
  sometimes came too early. They now wait for them.
- **Two tests were wrong about the corrected images or about time.** One counted Kafka and the databases as part of a failed
  application, although they continue on purpose. The other expected that a quota becomes smaller with each of three requests,
  but it also gets one place back each second.
- **The registry of a test stopped once while eleven images were uploaded.** Uploads alone brought it to its limit of 128 MB, but
  that it ended for this reason could not be repeated. It has 512 MB now, and a failed run shows its state.
- **Three more weaknesses appeared in the first pull requests:** a check for processes of `root` also saw the commands of
  other tests, a rate had no value because all requests were between two measurements, and the dependency review
  [is not available](../cicd/security-scanning.md#switching-more-on).

**Not explained:** once, a visitor got a single 503 while the demo was being prepared, when many containers
started at the same time. Nothing was lost, and the page asks again. It did not happen again, and a failed run now shows
the reason of the gateway.
