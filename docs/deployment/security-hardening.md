# Hardening

What was examined for a server on the internet, what was changed, and what remains open. The
[security architecture](../architecture/security.md) explains the rules of the application itself.

| Subject                           | State                                                                                                   | Checked by |
| --------------------------------- | ------------------------------------------------------------------------------------------------------- | ---------- |
| Users of the containers           | 10001 for the services, 101 for Nginx, and their own for PostgreSQL, Kafka and Redis. None is `root`    | `scenarios` |
| Read-only file systems            | All except Kafka, whose image writes its configuration at the start. **New:** PostgreSQL                | `configuration`, `scenarios` |
| Linux capabilities                | None, in no container                                                                                   | `configuration` |
| `no-new-privileges`               | Everywhere                                                                                              | `configuration` |
| Writable folders                  | `/tmp` in memory with a fixed size, the volumes, and the folder for logs                                | `configuration` |
| Networks                          | Six, and five without a way to the internet                                                             | `scenarios` |
| Memory                            | A limit for each container                                                                              | `configuration` |
| Number of processes               | A limit for each container. **New:** PostgreSQL, Kafka, Redis and both `-init`                          | `configuration` |
| Threads of a service              | **New:** 100 instead of 200                                                                             |            |
| Docker socket                     | No container has it, not even for logs or monitoring                                                    | `configuration` |
| Public ports                      | Only Nginx                                                                                              | `configuration`, `verify` |
| Trusted proxies                   | The gateway trusts only Nginx. **New:** Nginx trusts another proxy only if the settings say so          | `scenarios`, `releases` |
| Body, headers, time               | [Limits](reverse-proxy.md#limits) in Nginx and the gateway                                              | Tests of the gateway |
| Speed and simultaneous requests   | Quotas with Redis. **New:** [limits that do not need it](resource-protection.md)                        | `ConcurrencyLimitIT` |
| Headers, CSRF, cookies, sessions  | [Unchanged](../architecture/security.md)                                                                | `scenarios`, browser tests |
| Workspaces and calls of services  | [Unchanged](../adr/026-shared-services-with-separate-workspaces.md)                                     | `scenarios` |
| Metrics                           | Need a token, and Nginx does not pass them on                                                           | `verify` |
| Rights in the databases           | A service cannot change the structure, and the ledger cannot change or delete an entry                  | Tests of the services |
| Redis                             | One login with the commands that the gateway needs                                                      | `scenarios` |
| Logs                              | No address, cookie, token or body                                                                       | `scenarios` |
| Settings for development          | Fixed as off. `check` refuses a file that contains them, and the gateway does not start with them       | `configuration`, `scenarios` |
| Images of others                  | All by digest. Kafka, PostgreSQL and Redis [with corrections](../adr/046-corrected-images-of-others.md). The monitoring has [remaining findings](../cicd/remaining-findings.md) | `configuration`, GitHub |
| Packages in our own images        | **New:** updated with every build, because published images wait for weeks                              | GitHub |

## Threats, and what remains

| What somebody could do                       | What prevents or limits it                                                 | What remains |
| -------------------------------------------- | -------------------------------------------------------------------------- | ------------ |
| Use up the demo                              | [Limits](resource-protection.md) for addresses, visitors and everybody     | Many addresses can occupy the five places |
| Use a hole in a library or image             | Daily search, updates by Dependabot, containers without rights or internet | The time until somebody makes a new release |
| Change a dependency or an action on GitHub   | Lock files, checksums, actions by commit                                   | A bad version that we update to |
| Change the code through a pull request       | Workflows of pull requests get no secret and can only read                 | Somebody has to read the change |
| Put another image in place of ours           | The bundle names digests, and labels are compared                          | Bundle and images replaced together |
| Take over a service                          | No way to the internet or to other databases, no shell tools of the host   | It can name other workspaces to other services |
| Take over the server                         | No open port for the web. Firewall, updates and access are settings of the server | Everything on it, including the secrets |
| Delete all data, by mistake or on purpose    | Scripts refuse. Backups                                                    | The backups are on the same disk |

## Secrets

They are files that are [not encrypted](configuration.md#limits). [Replacing them](maintenance.md#replacing-secrets) is
described and takes one interruption.

On AWS, *Systems Manager Parameter Store* (without a fee for standard parameters) or *Secrets Manager* could keep them. This is
not implemented. The
server would read them with the role of its instance and write the same files before the start, so neither images nor
Compose files would change. That protects against a lost copy of the disk, and not against somebody who controls the
running server.

## Nobody else has looked at this

All of this was written and examined by the same person, with automatic tools. A review by somebody else is still missing.
