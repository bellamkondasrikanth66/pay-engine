# Server at AWS

The recommendation from before the deployment, and its state. PayEngine now runs on
[one EC2 server behind a Cloudflare Tunnel](server-architecture.md#the-public-demo). **The recommendation does not say how that
server was configured.** Prices change, so look at them before a decision.

## Recommended

| Part            | Choice                                                     | Why                                                                    |
| --------------- | ---------------------------------------------------------- | ---------------------------------------------------------------------- |
| Server          | One EC2 instance with **2 processors and 8 GB**, such as `t4g.large` (ARM) or `t3.large` (x86) | [Measured](resources.md): 2.7 GB for everything with ten visitors, and about 1 GB for [monitoring](../observability/resource-sizing.md) without logs and traces. The rest is for a start, a backup, other applications and the cache of Linux |
| Processor type  | ARM, if nothing else on the server needs x86               | Both kinds of images passed the [same tests](../cicd/container-images.md#both-processors) |
| Disk            | **40 GB** `gp3`, encrypted                                 | 15 GB for images of three releases and monitoring, 5 GB for data, 5 GB for backups, and 15 GB free |
| System          | A Linux with long support, automatic security updates, Docker Engine with Compose, and Python 3.7 or newer |                  |
| Swap            | 2 GB                                                       | For the seconds of a start, not as normal memory                       |
| Firewall        | With a tunnel, no open port for the web. Without one, only 443, and 80 for certificates. No SSH from everywhere: Session Manager needs no open port | Docker opens ports past the firewall of the server, but not past a security group |
| Backups         | A private S3 bucket, [encrypted before the upload](backup-and-restore.md#backups-in-another-place) | |
| Snapshots       | Once a day for the disk, in addition                       | A snapshot is not a backup: it is one moment of a running database      |

4 GB are too little: PayEngine alone would fit, but not together with a release change, monitoring and another application.

A `t` instance has a small constant speed and saves up credits for more. Without visitors, PayEngine needs 0.3 of a
processor on the laptop, which is about the constant speed of these instances. **This has to be measured there first.**

## Needed from the owner

| What                                | For                                                                |
| ----------------------------------- | ------------------------------------------------------------------ |
| AWS account with MFA and a budget alarm | Everything                                                     |
| A domain                            | The certificate, and the `__Host-` cookie. **Done**                |
| A role for GitHub with OIDC         | Optional. [Deployments](../cicd/release-management.md#deployment-from-github) without a stored key |
| Environments `release` and `production` on GitHub, with the owner as the approver | The workflows ask for them |
| The variable `RELEASE_PUBLISHING`   | Publishing images in GitHub's registry. **Done** for `1.0.0-rc.1`  |
| An address for alerts               | [Webhook](../observability/alerting.md#sending-alerts-somewhere), or another receiver |
| A decision about protection against floods | **Done:** Cloudflare in front                               |

## State of the steps

| Step                                                            | State                                                         |
| --------------------------------------------------------------- | ------------------------------------------------------------- |
| Publish a release from GitHub                                   | Done, `1.0.0-rc.1` on January 2, 2027                         |
| Public address with a certificate                               | Done, with Cloudflare                                         |
| Nginx [sees the real address](reverse-proxy.md#addresses-of-visitors) of visitors | Has to be confirmed on the server           |
| Firewall, updates and access                                    | Have to be confirmed on the server                            |
| Measure the release on the server                               | No result recorded                                            |
| Prove there that a rollback works                               | Needs a second release. [Tested](testing.md#releases-and-backups) on GitHub |
| Encrypted backups in another place, and a restoration from there | Open                                                         |
| Alerts that reach a person                                      | Open                                                          |
| A review by somebody else                                       | Open                                                          |

The [project handover](../PROJECT_HANDOVER.md#check-on-the-server) has the checklist.
