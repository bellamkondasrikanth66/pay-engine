# Troubleshooting

First look at the state, then at the output of the container:

```bash
./scripts/deploy-local.sh status
./scripts/deploy-local.sh logs payment-service
```

| What happens                                            | Reason and solution                                                                      |
| ------------------------------------------------------- | ---------------------------------------------------------------------------------------- |
| The browser warns about the certificate                 | Expected. See [Quick start](quick-start.md#start)                                        |
| "Nothing was started"                                   | `check` has refused the settings and says why                                            |
| `Pool overlaps with other one on this address space`    | Another network uses `172.31.83.0/28`. Choose another `EDGE_SUBNET`, then `start`        |
| `port is already allocated`                             | Change `WEB_PORT` **and** `PUBLIC_ORIGIN`. For monitoring, change its port               |
| A container has the state `Exited (137)`                | It was stopped by force, usually for lack of memory. Look at `stats`, and give Docker more memory or stop other containers |
| A service restarts again and again                      | Its last lines say why. Often a secret does not fit to an existing volume, see below     |
| `password authentication failed for user "postgres"`    | The volume is older than the secrets, for example because `.deploy/` was deleted. Restore the old folder. If the data is not needed, [delete the deployment](quick-start.md#delete-everything) |
| The page opens, but every change is refused with 403    | The address in the browser is not `PUBLIC_ORIGIN`, for example `127.0.0.1` instead of `localhost` |
| "Too many demos" after a few launches                   | `DEMO_LAUNCHES_PER_HOUR`. With Docker Desktop, all visitors have [the same address](reverse-proxy.md#addresses-of-visitors) |
| 503 `SESSION_STORE_UNAVAILABLE`                         | Redis is not running. Afterwards, all visitors begin with a new demo                     |
| 502 or 504 with `outcome: UNKNOWN`                      | The gateway or a service was interrupted. The payment may exist. Repeat it only with the same key |
| Everything is very slow                                 | The computer is swapping memory. Stop the monitoring, or the development environment     |
| The first build fails with a network error              | Maven Central, npm or Docker Hub did not answer. Run `build` again; what was downloaded is kept |
| The build needs too much disk space                     | `docker system df` shows how much. `docker builder prune` empties the cache of **all** projects on this computer |

## Looking inside

```bash
./scripts/deploy-local.sh compose exec postgres psql -U postgres -d payment_db
./scripts/deploy-local.sh compose exec redis redis-cli --user gateway --askpass
./scripts/deploy-local.sh compose exec kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:19092 --list
```

Never change records by hand. The ledger refuses it, and reconciliation would report the rest.

To follow one request through all services, take the `X-Correlation-Id` of its answer:

```bash
./scripts/deploy-local.sh logs | grep '8d1f0c1e-5a7b-4a55-9a58-0d7f2f0f6a11'
```
