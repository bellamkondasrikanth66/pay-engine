# ADR 042: A release is a manifest with digests

- **Status:** Accepted
- **Date:** 2027-01-01

## Context

Eight images, the Compose files and the scripts belong together. A server with 8 GB cannot compile them next to the running
application. If it downloads images by tag instead, a moved tag or a forgotten image would mix two versions, and
nobody would notice until money is involved.

## Decision

- **A bundle with one manifest.** `release.json` names the version, the commit, the digest of each image, the checksum of each
  file, and which tables the programs understand.
- **Three independent checks:** Docker compares the digest with the content, the program compares the label of each image with
  the manifest, and each file with its checksum.
- **Preparing and deploying are two steps.** Downloading takes minutes and may fail, and changes nothing that runs.
- **Each version has its own folder** with its own Compose files. A rollback uses the older files as they were.
- **The same Compose files as on a laptop,** with a small [addition](../../docker-compose.server.yml) that replaces "build"
  by digests. The tests for networks, rights and secrets therefore count for both.
- **Python without packages.** The server needs nothing but Docker and Python, which Linux already has.
- **One lock for everything that changes a deployment,** kept by the operating system. It ends with the program, also after a
  crash.

## Alternatives considered

- **`git pull` and build on the server:** needs memory, minutes, and all of Maven and npm on the server.
- **Kubernetes with Helm, or Nomad:** solve this and much more, and need more memory than PayEngine itself.
- **Ansible or Terraform:** useful for the server around it. For one Compose project, they would only call these scripts.
- **Blue and green:** two copies at the same time need twice the memory. See
  [what one server means](../deployment/server-architecture.md#what-one-server-means).

## Consequences

- Each deployment interrupts PayEngine for about a minute.
- The server does not check a signature by itself, see [Deployment](../deployment/deployment.md#who-can-decide-what-is-deployed).
