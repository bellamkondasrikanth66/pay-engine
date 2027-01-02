# Images

[ADR 038](../adr/038-container-images.md) explains the decisions.

| File                                                                                  | Images                          |
| ------------------------------------------------------------------------------------- | ------------------------------- |
| [`infrastructure/docker/service.Dockerfile`](../../infrastructure/docker/service.Dockerfile) | The gateway and the six services |
| [`infrastructure/docker/web.Dockerfile`](../../infrastructure/docker/web.Dockerfile)  | Nginx with the page             |
| [`kafka`](../../infrastructure/docker/kafka.Dockerfile), [`postgres`](../../infrastructure/docker/postgres.Dockerfile), [`redis`](../../infrastructure/docker/redis.Dockerfile) | The official images [with corrections](../adr/046-corrected-images-of-others.md) |

```mermaid
flowchart LR
    SRC["Source code"] --> MVN["build<br/>JDK, Maven once"]
    CACHE[("Cache of<br/>Maven packages")] -.-> MVN
    MVN --> A["application<br/>JAR as layers"]
    A -->|"7 times"| S["JRE, libraries, program<br/>user 10001"]
    SRC --> NODE["build<br/>Node.js, npm ci"]
    NODE --> W["Nginx, page, headers<br/>user 101"]
```

## Content of a service image

| Layer                        | Changes                               |
| ---------------------------- | ------------------------------------- |
| Alpine Linux and a Java 21 JRE | With an update of the Dockerfile    |
| Libraries                    | With an update of a dependency        |
| The program                  | With every change of the code         |

There is no compiler, no Maven, no source code and no secret in it. The [sizes](resources.md#images) were measured.

Inside the container, nothing can be written except `/tmp`, in memory, and the folder for log files. It has no Linux
capabilities, and no program in it can get more rights than it has.

## Java

`-Xmx180m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:+ExitOnOutOfMemoryError`

| Option                      | Effect                                                                                    |
| --------------------------- | ----------------------------------------------------------------------------------------- |
| `-Xmx180m`                  | Objects of a program get at most 180 MB. Java needs about as much again for other things  |
| `UseSerialGC`               | The simplest garbage collection, which needs the least memory with so small a heap        |
| `TieredStopAtLevel=1`       | Less optimization. It saves memory and processor time at the start, and costs speed under constant high load |
| `ExitOnOutOfMemoryError`    | A program that has run out of memory ends and is started again, instead of continuing half-broken |

## ARM and x86

All base images exist for `linux/arm64` and `linux/amd64`. Java bytecode and the page are the same for both, so only
the small last stage differs. An image is made for the processor of the computer that builds it. For another one:

```bash
DOCKER_DEFAULT_PLATFORM=linux/amd64 ./scripts/deploy-local.sh build
```

On an ARM computer, `fraud-service` and `web` were built for `linux/amd64` in this way, and the service started in an
emulation until it needed its database. The complete application ran on ARM only.

Building the same files twice gives the same image, so `start` then replaces nothing.

For a release, [all eleven images are built for both](../cicd/container-images.md#both-processors) and tested on both.

## Updating a base image

Each build installs the corrected packages of Alpine in addition, because published images wait for weeks. The argument
`PACKAGES_OF` is the day of these packages: another value ignores the cache. A release uses the day of its build.

Change version **and** checksum. This prints the checksum for all processors:

```bash
docker buildx imagetools inspect eclipse-temurin:21-jre-alpine
```

With a newer Kafka, look whether it already contains corrected libraries. If so, remove the lines that replace them.
