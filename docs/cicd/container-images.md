# Container images

[Images](../deployment/images.md) describes what is in them. This page is about building and storing them for a release.

```mermaid
flowchart LR
    SRC["Commit"] --> J["Java, once"] & N["Page, once"]
    J --> A["7 services<br/>x86"] & B["7 services<br/>ARM"]
    N --> C["web x86"] & D["web ARM"]
    O["Official images of Kafka,<br/>PostgreSQL and Redis"] --> P["with corrections<br/>x86 and ARM"]
    A & B & C & D & P --> T["Trivy<br/>22 images"] --> M["Bundle<br/>11 digests"]
```

[`bake.hcl`](../../infrastructure/docker/bake.hcl) builds all eleven images in one go. Java bytecode and the page are the
same for both processors, so they are made once, on the processor of the builder. Only the last stage, which installs
Alpine packages and creates a user, runs for each processor.

## Both processors

| Statement                                        | How it is known                                                        |
| ------------------------------------------------ | ---------------------------------------------------------------------- |
| All eleven images exist for x86 and ARM          | The build fails if the list of an image does not name exactly both     |
| They **run** on x86 and on ARM                   | Complete deployments with the same tests, on real computers with each processor. They build the images themselves |
| The published images run                         | Release `1.0.0-rc.1` is the [public demo](../deployment/server-architecture.md#the-public-demo), on one of the two kinds |

So ARM is not only emulated: GitHub offers real ARM computers. The [results](../deployment/testing.md#on-github) are
with the other tests. AWS Graviton has another ARM processor than both of them, so a first start there is still a test.

## Names

```text
ghcr.io/bellamkondasrikanth66/pay-engine/payment-service:1.2.0          for people
ghcr.io/bellamkondasrikanth66/pay-engine/payment-service:sha-<commit>   for people
ghcr.io/bellamkondasrikanth66/pay-engine/payment-service@sha256:...     for the server
```

The workflow takes the owner and the name from the repository, so a copy of it publishes to its own place. There is no
`latest`. A tag can be moved, a digest cannot, and therefore a deployment only ever uses digests.

## Attached to each image

- **Labels** for version, commit, time of the commit and address of the source. A deployment compares them.
- **The list of all parts** (SBOM) and **how it was built** (provenance), made by BuildKit. The build fails without a
  complete list.

The same commit and the same day give the same packages. Another day may not, because corrected packages are installed.
What exactly is in an image is therefore told by its list of parts, and not by the commit alone.

## Registry

GitHub's own registry (GHCR) fits, because the workflow can sign in with the token that GitHub gives it for a few
minutes. No password has to be created. All eleven images of `1.0.0-rc.1` are there for both processors.

| Subject               | State                                                                                              |
| --------------------- | -------------------------------------------------------------------------------------------------- |
| Who may write         | Only the job `publish`, after a person has agreed                                                  |
| Who may read          | Everybody. The packages are public, so a server needs no login. New packages begin as private, and making them public cannot be undone |
| Costs                 | Free for public packages. Private ones share a small free amount, about one release                |
| How long              | All releases that run, the one before, and those of every backup. Nothing deletes images by itself |
| Cleaning up           | By hand in the settings of the package, the oldest first. An image for two processors consists of several entries without a name, which belong to it and must stay |
