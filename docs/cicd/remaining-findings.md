# Remaining findings

State of January 1, 2027, with Trivy 0.77.0 and its list of the same day. Only vulnerabilities for which a correction
exists are listed. None is hidden from the scanner: each run of [Containers](github-actions.md) shows them again.

| Images                                | Critical before | High before | Critical now | High now |
| ------------------------------------- | --------------: | ----------: | -----------: | -------: |
| Gateway, services and page            |               0 |           0 |            0 |        0 |
| Kafka                                 |               1 |          27 |            0 |        0 |
| PostgreSQL                            |               1 |          32 |            0 |        0 |
| Redis                                 |               0 |           9 |            0 |        0 |
| Monitoring, seven images              |               0 |          44 |            0 |       44 |
| **All, each finding counted once**    |           **2** |      **96** |        **0** |   **44** |

Medium findings went down from 184 to 135, low ones from 35 to 22. A finding is one vulnerability in one version of one
package, so the same hole in two packages counts twice, and a package that several images share counts once. That is why the
columns do not add up. [ADR 046](../adr/046-corrected-images-of-others.md) explains what was corrected, and how.

## High findings of the monitoring

The 44 findings are 19 vulnerabilities. **Review date of all of them: February 1, 2027,** or earlier if Dependabot suggests newer images.

What limits all of them: the monitoring is optional, and its ports are open on the own computer only. The containers run without
capabilities and with limited memory. Nobody outside can send anything to them, so an attacker would first have to be in a
service or have an account on the server.

### In Go programs

Only the publisher can compile these programs again. All are the newest version of their line.

| Finding | Component | Installed | Fixed in | Does it apply here? | Mitigation | Why not now |
| ------- | --------- | --------- | -------- | ------------------- | ---------- | ----------- |
| CVE-2026-97044 | Go `net/http` and `golang.org/x/net`, in Alertmanager, Alloy, Grafana's data sources, Loki, Prometheus, Tempo | Go 1.26.10, 1.27.3, 1.27.4; x/net 0.61.0 to 0.63.0 | Go 1.26.12, 1.27.5; x/net 0.64.0 | Hardly. Somebody has to choose the name of a host, and all are fixed in files | Limits for the processor | No newer images |
| CVE-2026-97048 | Go `mime`, same programs without Alloy | Go as above | Go 1.26.12, 1.27.5 | In theory. A crafted header needs much memory, and only a local user or a service can send it | Memory limits, restart | No newer images |
| CVE-2026-97049 | Go `mime/multipart`, same programs without Alloy | Go as above | Go 1.26.12, 1.27.5 | No uploads are accepted from others. Otherwise as before | Memory limits, restart | No newer images |
| CVE-2026-97053 | Go `net/http`, same programs without Alloy | Go as above | Go 1.26.12, 1.27.5 | No. It needs an HTTPS proxy, and none is configured | Not needed | No newer images |
| CVE-2026-97050 | Go `encoding/json`, in Alertmanager, Grafana's data sources, Prometheus, Tempo | Go 1.27.3, 1.27.4 | Go 1.27.5 | In theory, like 97048 | Memory limits, restart | No newer images |
| CVE-2026-78661 | `golang.org/x/net/html` in Alertmanager | 0.61.0 | 0.62.0 | No. Alertmanager gets no HTML from others | Not needed | No newer image |
| GHSA-vf52-ppm4-c35w | OpenTelemetry `configgrpc` and `confighttp` in Tempo | 0.153.0 | 1.71.0 | **Yes,** with full monitoring. A program in the network of the services could fill the memory of Tempo | Limit of 288 MB. Traces would be lost, and no payment depends on them. Basic monitoring has no Tempo | No newer image |
| CVE-2026-21728 | `grafana/tempo` in the Tempo data source of Grafana | 1.5.1 (September 2026) | 2.8.4, 2.9.2, 2.10.2 | No. It concerns the server, and this is only the library for its format. Tempo itself is 3.1.2 | Not needed | No newer image |
| CVE-2026-28377 | As before | As before | 2.10.3 | No, for the same reason. No S3 either | Not needed | No newer image |

### In packages of the system

These could be corrected like those of Kafka. But none of them is used, so more images of our own would cost work with each
update and protect nothing.

| Finding | Component | Installed | Fixed in | Does it apply here? | Mitigation | Why not now |
| ------- | --------- | --------- | -------- | ------------------- | ---------- | ----------- |
| CVE-2026-124747 | `busybox`, `busybox-binsh`, `ssl_client` in Grafana and Python | 1.37.0-r31, 1.38.0-r9 | 1.37.0-r35, 1.38.0-r12 | No. It needs `wget` to continue a download by FTP | Not needed | Not used |
| CVE-2026-140044 | The same three in Grafana | 1.37.0-r31 | 1.37.0-r32 | No. It concerns BusyBox as a web server | Not needed | Not used |
| CVE-2026-38754 | The same three in Grafana | 1.37.0-r31 | 1.37.0-r33 | No. Somebody would have to choose the text of a shell script | Not needed | Not used |
| CVE-2026-107494 | `libcrypto3`, `libssl3` in Grafana | 3.5.9-r0 | 3.5.10-r0 | No. It concerns QUIC, and Go has its own TLS | Not needed | Not used |
| CVE-2026-124709 | The same two in Grafana | 3.5.9-r0 | 3.5.9-r2 | No, as before | Not needed | Not used |
| CVE-2026-150246 | `login`, `passwd` in Alloy | 4.13-4ubuntu3.2 | 4.13-4ubuntu3.4 | No. Root would have to run `usermod` with a chosen name. Alloy is not root | No new privileges | Not used |
| CVE-2026-119586 | `sqlite-libs` in Python | 3.54.1-r0 | 3.54.1-r1 | No. The program that receives alerts has no database | Not needed | Not used |
| CVE-2026-154739, CVE-2026-154740 | As before | 3.54.1-r0 | 3.54.1-r2 | No, as before | Not needed | Not used |
| CVE-2025-47273 | `setuptools` in Python | 70.3.0 | 78.1.1 | No. Nothing is installed when the container runs | Read-only files | Not used |

## At the review

1. Are there newer images? Dependabot suggests them each month.
2. Run `Containers` by hand and compare its list with this page.
3. If Tempo still has no correction, decide whether full monitoring is needed on a public server. **Basic monitoring is enough there.**

## Development

The databases of development still use the official images with the old findings, on ports of this computer only. They are not
replaced automatically, because that restarts them.

## What this is not

A scanner compares names and versions with a list. It finds no mistakes in our own design, and it misses whatever is not on the list
yet. The judgements above are our own. Nobody independent has examined PayEngine.
