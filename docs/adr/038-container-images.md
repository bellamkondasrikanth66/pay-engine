# ADR 038: One build for all service images

- **Status:** Accepted
- **Date:** 2027-01-01

## Context

Seven Spring Boot services and the page have to become container images. They are parts of one Maven project and share
libraries in `libs/`. Images are built on a computer with 8 GB of memory, later perhaps for servers with another
processor. Whoever gets an image must not find a secret, a backup or the history of the repository in it.

## Decision

- **One Dockerfile for all services,** [`service.Dockerfile`](../../infrastructure/docker/service.Dockerfile). The
  arguments `SERVICE` and `PORT` choose one. The stage that compiles has no such argument, so Docker runs it once and
  all seven images use its result.
- **Three stages:** compile with a JDK, take the JAR apart into layers, and run with a JRE only. Libraries are a layer
  of their own, so a change of the code replaces a few hundred kilobytes and not the whole application.
- **The page is built in its own image** and delivered by Nginx. Node.js and its packages do not remain.
- **Images from others are fixed by version and checksum.** The same commit gives the same base, and an update is a
  visible change of a file.
- **Nothing reaches a build unless it is listed.** [`.dockerignore`](../../.dockerignore) excludes everything and then
  allows a few folders. A new file with secrets is left out without anybody thinking of it.
- **The programs run as a user without rights** (10001, or 101 for Nginx), in containers that cannot be written to.
- **Java stays process 1.** `JDK_JAVA_OPTIONS` passes the options without a shell script, so a request to stop arrives
  and the service finishes its work.
- **Maven compiles on the processor of the computer.** The result is the same bytecode for ARM and x86. Only the last
  stage depends on the processor, and it runs just a few commands.

## Alternatives considered

### A Dockerfile for each service

Seven files with the same content, and seven Maven runs or an agreement about a base image that has to exist first.

### Jib, or Spring Boot's Buildpacks

Both build good images without a Dockerfile. Jib adds a Maven plugin with its own configuration and bypasses the
Docker build that the page needs anyway. Buildpacks download large builder images and calculate memory themselves, with
larger results than what was [measured here](../deployment/resources.md) to be enough.

### Native images with GraalVM

They need much less memory and start in less than a second. Each build takes several minutes and several gigabytes,
and Hibernate, Kafka and the tests would all have to work in this form first. It would be the strongest step if the
memory of a server became a real problem.

### Tests during the image build

The integration tests start containers themselves, which a build cannot do without access to Docker. They run before.

## Consequences

- The first build downloads all Maven and npm packages. Later builds take them from a cache that stays on the computer.
- A change in any service compiles all seven again, which takes less than a minute.
- All services have the same settings for Java by default. A service with other needs gets them in the Compose file.
- Security updates of Java, Alpine or Nginx need a new version and checksum in the Dockerfile. Nobody does that
  automatically yet.
