# Release management

A release is a **version, a commit, eleven images by digest, and the files to start them**.

| Version      | Tag             | Commit    | Published                                              |
| ------------ | --------------- | --------- | ------------------------------------------------------ |
| `1.0.0-rc.1` | `v1.0.0-rc.1`   | `a78e498` | January 2, 2027. Runs as the [public demo](../deployment/server-architecture.md#the-public-demo) |

## Version

[Semantic versioning](https://semver.org): `1.2.0`, or `1.2.0-rc.1` for a candidate.

| Change                                                              | Example            |
| ------------------------------------------------------------------- | ------------------ |
| A correction, or only newer packages                                | `1.0.0` → `1.0.1`  |
| Something new, also new tables that older programs do not notice    | `1.0.1` → `1.1.0`  |
| Older programs cannot work with the new tables, or the API changes  | `1.1.0` → `2.0.0`  |

Maven keeps `0.1.0-SNAPSHOT` for all modules. The version of a release is in the labels and the manifest, so it does not
need a commit of its own.

## The bundle

`payengine-1.2.0.tar.gz` has about 100 KB: `release.json` and the Compose files, scripts and settings of this commit.

```json
{
  "schema": 1,
  "version": "0.1.0-test.1",
  "commit": "0858ba9434d47f109478ed779c3d69f4debb3f08",
  "created": "2027-01-01T21:04:53Z",
  "built": "2027-01-01T21:06:27Z",
  "platforms": ["linux/amd64", "linux/arm64"],
  "registry": "localhost:5055/payengine",
  "images": {"account-service": "sha256:...", "web": "sha256:..."},
  "databases": {"payment_db": {"version": 12, "oldestCompatible": 12}},
  "security": {"scanned": true, "scanner": "trivy", "findings": {"CRITICAL": 0, "HIGH": 0}, "withRepair": 0},
  "files": {"docker-compose.deploy.yml": "<sha256>"},
  "notes": ["feat: ..."]
}
```

(Shortened. The numbers in `security` are an example.)

`databases` decides whether [a rollback](../deployment/rollback.md) is possible. `notes` are the messages of all commits since
the last version.

## Making one here

With a registry that exists only on this computer, as all tests do it:

```bash
./scripts/test-deployment.sh registry
export RELEASE_REGISTRY=localhost:5055/payengine RELEASE_PLATFORMS=linux/arm64
./scripts/release.sh build 0.1.0-try.1
./scripts/release.sh validate target/release/payengine-0.1.0-try.1.tar.gz
```

`build` refuses changes without a commit. If one image cannot be built, there is no bundle.

## Making one on GitHub

1. Everything is on `main`, and its three workflows have passed.
2. Examine [`database-compatibility.json`](../../infrastructure/release/database-compatibility.json) if there is a new migration.
3. `git tag v1.2.0 && git push origin v1.2.0`

The workflow *Release* refuses a tag that is not on `main`, and a commit without successful runs of CI, Security and
Containers. It builds for both processors, searches for vulnerabilities and keeps the bundle for seven days. Then it
publishes, if that is switched on.

## Publishing

It was switched on for `1.0.0-rc.1`. It needs these settings of the repository:

1. *Settings → Environments → release*: the owner as a required reviewer, and only tags `v*`. For a public repository, this is free.
2. *Settings → Secrets and variables → Actions → Variables*: `RELEASE_PUBLISHING` = `enabled`.

Then the job `publish` waits for the consent of the reviewer. It builds the images again, searches them again, stores them in
[GitHub's registry](container-images.md#registry), and creates a **draft** of a release on GitHub. Only the owner publishes the draft. A
version that was published before is refused.

No password or token has to be created for this.

## Proof of origin

The workflow signs the bundle with its own identity, which GitHub confirms for a few minutes. There is no key
that could be stolen. Since the bundle contains the digests, this also covers the images:

```bash
gh attestation verify payengine-1.2.0.tar.gz --repo bellamkondasrikanth66/pay-engine
```

## Deployment from GitHub

Releases are deployed by hand [on the server](../deployment/deployment.md). The workflow *Deploy* is only a preparation and has
never run. It would check the tag, the results of all four workflows, the signature and the content of the bundle. Then it
ends, because **it is not connected to the server**.

Before it can do more, somebody has to

1. create the environment `production` with the owner as a required reviewer,
2. create a role at AWS that trusts only this repository and this environment (OIDC). Then GitHub needs no stored key,
3. replace the last step with a command through AWS Systems Manager. The server itself runs `release.sh prepare` and `deploy`
   or `rollback`. It needs no open port, and nobody an SSH key,
4. set the variable `DEPLOYMENT_ENABLED` to `true`.

The run shows who wanted what and how it ended, and the server keeps its own `history.jsonl`.
