# Quick start

## What you need

- Docker with Compose 2.24.4 or newer. Docker Desktop works. Docker should have at least 4 GB of memory.
- `bash` and `openssl`, which macOS and most Linux systems already have. `python3` 3.7 or newer for `verify` and
  `smoke`.
- About 6 GB of free disk space for the images and the cache of the first build.

Java, Node.js and Maven are not needed.

## Start

```bash
git clone https://github.com/bellamkondasrikanth66/pay-engine.git
cd pay-engine
./scripts/deploy-local.sh init     # settings, random secrets and a certificate in .deploy/
./scripts/deploy-local.sh build    # eleven images, the first time with all downloads
./scripts/deploy-local.sh start    # waits until everything is ready
```

Then open **https://localhost:8443** and choose **Launch Interactive Demo**.

**The browser warns about the certificate.** That is correct: this deployment has created it itself, and nobody else
knows it. Accept it for this page only. Do not add it to the trusted certificates of the computer.

[Resources](resources.md#time) says how long each step takes.

## Check

```bash
./scripts/deploy-local.sh verify   # changes nothing
./scripts/deploy-local.sh smoke    # uses the demo like a visitor: a payment, a refund, a notification
```

## All commands

| Command                        | What it does                                                                         |
| ------------------------------ | ------------------------------------------------------------------------------------ |
| `init`                         | Creates the settings, secrets and certificate that are missing. Changes nothing else |
| `check`                        | Refuses unsafe settings. Also runs before every start                                |
| `build`                        | Builds the images                                                                    |
| `start`                        | Starts everything without monitoring                                                 |
| `start monitoring`             | Also Prometheus, Alertmanager and Grafana                                            |
| `start full`                   | Also traces and logs. Needs [much more memory](monitoring.md)                        |
| `status`                       | Containers and addresses                                                             |
| `logs payment-service --follow` | Output of one container, or of all                                                  |
| `stats`                        | Memory and processor                                                                 |
| `restart payment-service`      | Restarts one container                                                               |
| `verify`, `smoke`              | See above                                                                            |
| `stop`                         | Stops everything. **All data is kept**                                               |
| `compose ...`                  | Any other command of Docker Compose for this deployment                              |

Each one is called as `./scripts/deploy-local.sh <command>`.

## After a change of the code

```bash
./scripts/deploy-local.sh build
./scripts/deploy-local.sh start    # replaces only the containers whose image has changed
```

## Delete everything

No command above deletes data. This is a script of its own:

```bash
./scripts/deploy-delete.sh payengine-deploy          # shows what would be deleted
./scripts/deploy-delete.sh payengine-deploy --yes    # deletes the containers and ALL their data
```

It deletes only what Docker knows to belong to this deployment. It refuses the development environment. The folder
`.deploy/` and the images remain.
