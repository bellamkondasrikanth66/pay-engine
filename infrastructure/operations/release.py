#!/usr/bin/env python3
"""Releases of PayEngine: ./scripts/release.sh. See docs/cicd/release-management.md and docs/deployment/deployment.md.

Where a release is made:
  build <version>               builds all images, sends them to the registry RELEASE_REGISTRY and writes the bundle.
                                scripts/ci/build-release.sh also searches them for vulnerabilities before that

Where it is deployed. DEPLOY_HOME chooses the deployment:
  validate <bundle>             checks a bundle without changing anything
  prepare <bundle>              checks a bundle, keeps its files and downloads its images. What runs is not changed
  deploy <version> [--dry-run]  replaces the running version, with a short interruption
  rollback [version] [--dry-run]
                                returns to an older version, if the databases allow it
  verify                        checks the running version, and uses the demo once
  status                        shows the running version and the prepared ones
  history                       shows what was done and how it ended
"""
import gzip
import hashlib
import io
import json
import os
import re
import subprocess
import tarfile
import time
from pathlib import Path

from common import (DATABASES, HOME, PORTS, ROOT, Refused, check_space, checksum, compose, container, deploy,
                    lock, main, now, run, say, schema_versions, setting, write)

IMAGES = tuple(sorted(PORTS)) + ("web",)
VERSION = re.compile(r"^(0|[1-9]\d{0,5})\.(0|[1-9]\d{0,5})\.(0|[1-9]\d{0,5})(-[0-9a-z]+(\.[0-9a-z]+)*)?$")
DIGEST = re.compile(r"^sha256:[0-9a-f]{64}$")
REGISTRY = re.compile(r"^[a-z0-9.-]+(:\d+)?(/[a-z0-9._-]+)+$")
PLATFORM = {"x86_64": "linux/amd64", "amd64": "linux/amd64", "aarch64": "linux/arm64", "arm64": "linux/arm64"}
# What a server needs of this repository. The source code and the tools to build it are not among it.
FILES = ("docker-compose.deploy.yml", "docker-compose.server.yml", ".env.deploy.example", "scripts/deploy-local.sh",
         "scripts/deploy-delete.sh", "scripts/release.sh", "scripts/backup.sh", "infrastructure/deploy",
         "infrastructure/operations", "infrastructure/observability", "infrastructure/postgres", "infrastructure/kafka",
         "infrastructure/redis", "infrastructure/release", "performance/finances.py")
RELEASES = HOME / "releases"
# Images and files of a release, with some room for the databases to grow meanwhile.
SPACE = 3072
MEMORY = 3500


# ---------------------------------------------------------------------------------------------- the manifest
def check_manifest(manifest, registry=None):
    """Everything that is used later is checked here, so nothing in a manifest can surprise a command."""
    def need(good, what):
        if not good:
            raise Refused("The release is not valid: %s" % what)

    need(isinstance(manifest, dict) and manifest.get("schema") == 1, "this tool does not know its format")
    need(VERSION.match(str(manifest.get("version"))), "its version is not a semantic version")
    need(re.match(r"^[0-9a-f]{40}$", str(manifest.get("commit"))), "its commit is missing")
    for name in ("created", "built"):
        need(re.match(r"^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ$", str(manifest.get(name))), "the time \"%s\" is missing" % name)
    need(REGISTRY.match(str(manifest.get("registry"))), "its registry is not a valid address")
    if registry:
        need(manifest["registry"] == registry,
             "its images come from %s, but RELEASE_REGISTRY allows only %s" % (manifest["registry"], registry))
    platforms = manifest.get("platforms")
    need(isinstance(platforms, list) and platforms and set(platforms) <= set(PLATFORM.values()), "its platforms are missing")
    images = manifest.get("images")
    need(isinstance(images, dict) and set(images) == set(IMAGES), "it does not have exactly the images %s" % ", ".join(IMAGES))
    for name, digest in images.items():
        need(DIGEST.match(str(digest)), "the image %s has no digest" % name)
    need(len(set(images.values())) == len(images), "two images are the same")
    databases = manifest.get("databases")
    need(isinstance(databases, dict) and set(databases) == set(DATABASES), "it does not describe exactly the six databases")
    for name, one in databases.items():
        need(isinstance(one, dict) and all(type(one.get(key)) is int for key in ("version", "oldestCompatible"))
             and 0 < one["oldestCompatible"] <= one["version"], "the compatibility of %s is missing" % name)
    files = manifest.get("files")
    need(isinstance(files, dict) and files, "it has no files")
    for name, digest in files.items():
        need(re.match(r"^[A-Za-z0-9._/-]+$", name) and not name.startswith("/") and ".." not in name.split("/"),
             "a file has an unsafe name")
        need(re.match(r"^[0-9a-f]{64}$", str(digest)), "a file has no checksum")
    for name in FILES:
        need(any(one == name or one.startswith(name + "/") for one in files), "%s is missing" % name)
    need(isinstance(manifest.get("security"), dict), "it does not say whether its images were searched for vulnerabilities")
    need(isinstance(manifest.get("notes"), list), "its notes are missing")
    return manifest


def read_bundle(bundle):
    """The manifest and the content of each file. Nothing is written, and only files that the manifest names are read."""
    try:
        with tarfile.open(str(bundle), "r:gz") as archive:
            members = {one.name: one for one in archive.getmembers()}
            if len(members) > 500 or sum(one.size for one in members.values()) > 50 * 1048576:
                raise Refused("The bundle is far larger than a release")
            if "release.json" not in members or not members["release.json"].isfile():
                raise Refused("The bundle has no manifest release.json")
            manifest = check_manifest(json.loads(archive.extractfile(members["release.json"]).read().decode("utf-8")))
            if set(members) != {"release.json"} | {"files/" + name for name in manifest["files"]}:
                raise Refused("The bundle does not have exactly the files of its manifest")
            contents = {}
            for name in manifest["files"]:
                member = members["files/" + name]
                if not member.isfile():
                    raise Refused("%s is not a plain file" % name)
                contents[name] = (archive.extractfile(member).read(), 0o755 if member.mode & 0o100 else 0o644)
    except (OSError, EOFError, ValueError, tarfile.TarError) as error:
        raise Refused("The bundle %s cannot be read: %s" % (bundle, error))
    for name, digest in manifest["files"].items():
        if hashlib.sha256(contents[name][0]).hexdigest() != digest:
            raise Refused("%s was changed after the release was built" % name)
    return manifest, contents


def write_bundle(manifest, target, root=ROOT):
    """Without times and names of this computer, so that the same release gives the same file."""
    with open(str(target), "wb") as raw:
        with gzip.GzipFile(filename="", mode="wb", fileobj=raw, mtime=0) as packed, \
                tarfile.open(fileobj=packed, mode="w", format=tarfile.PAX_FORMAT) as archive:
            text = (json.dumps(manifest, indent=2, sort_keys=True) + "\n").encode("utf-8")
            parts = [("release.json", text, 0o644)]
            for name in sorted(manifest["files"]):
                file = root / name
                parts.append(("files/" + name, file.read_bytes(), 0o755 if os.access(str(file), os.X_OK) else 0o644))
            for name, content, mode in parts:
                member = tarfile.TarInfo(name)
                member.size, member.mode = len(content), mode
                archive.addfile(member, io.BytesIO(content))


def release_files(root=ROOT):
    """Only files that Git knows, so nothing private gets into a bundle."""
    names = run("git", "ls-files", "--", *FILES, cwd=str(root)).stdout.splitlines()
    return {name: checksum(root / name) for name in names}


def create_manifest(version, commit, created, registry, platforms, images, security, notes, files):
    databases = json.loads((ROOT / "infrastructure/release/database-compatibility.json").read_text(encoding="utf-8"))
    return check_manifest({
        "schema": 1, "version": version, "commit": commit, "created": created, "built": now(), "registry": registry,
        "platforms": platforms, "images": images, "files": files, "security": security, "notes": notes,
        "databases": {name: {"version": one["version"], "oldestCompatible": one["oldestCompatible"]}
                      for name, one in databases.items()}})


# ---------------------------------------------------------------------------------------------- making a release
def option(arguments, name, default=None):
    if name not in arguments:
        return default
    at = arguments.index(name)
    if at + 1 >= len(arguments):
        raise Refused("%s needs a value" % name)
    value = arguments[at + 1]
    del arguments[at:at + 2]
    return value


def build(arguments):
    """With --images-only, the bundle follows later with "package", when the images have been searched."""
    images_only = "--images-only" in arguments
    arguments = [value for value in arguments if value != "--images-only"]
    output = ROOT / "target/release"
    if len(arguments) != 1 or not VERSION.match(arguments[0]):
        raise Refused("Which version? For example: build 1.0.0")
    version = arguments[0]
    registry = os.environ.get("RELEASE_REGISTRY", "")
    if not REGISTRY.match(registry):
        raise Refused("RELEASE_REGISTRY has to name the registry, for example localhost:5055/payengine")

    def git(*command):
        return run("git", *command, cwd=str(ROOT)).stdout.strip()

    if git("status", "--porcelain"):
        raise Refused("There are changes without a commit. A release must be one exact commit")
    commit = git("rev-parse", "HEAD")
    seconds = git("log", "-1", "--format=%ct")
    created = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(int(seconds)))
    platforms = os.environ.get("RELEASE_PLATFORMS", "linux/amd64,linux/arm64")
    source = re.sub(r"(\.git)?$", "", git("remote", "get-url", "origin"), count=1) if git("remote") else ""
    output.mkdir(parents=True, exist_ok=True)
    metadata = output / "metadata.json"
    say("Building %s from %s for %s" % (version, commit[:12], platforms))
    done = subprocess.run(
        ["docker", "buildx", "bake", "--file", "infrastructure/docker/bake.hcl", "--metadata-file", str(metadata),
         # Times within the layers would otherwise differ between two builds of the same commit.
         "--set", "*.output=type=registry,rewrite-timestamp=true"], cwd=str(ROOT),
        env={**os.environ, "REGISTRY": registry, "VERSION": version, "COMMIT": commit, "CREATED": created,
             "SOURCE": source if source.startswith("https://github.com/") else "", "PLATFORMS": platforms,
             "SOURCE_DATE_EPOCH": seconds})
    if done.returncode:
        raise AssertionError("The images could not be built, so there is no release %s" % version)
    write(output / "release-parts.json", json.dumps({
        "version": version, "commit": commit, "created": created, "registry": registry, "platforms": platforms.split(","),
        "images": {name: json.loads(metadata.read_text(encoding="utf-8")).get(name, {}).get("containerimage.digest")
                   for name in IMAGES}}, indent=2) + "\n")
    if not images_only:
        package([version])


def package(arguments):
    """Writes the bundle for the images that "build" has made. --scan names what the search for vulnerabilities found."""
    scan, output = option(arguments, "--scan"), ROOT / "target/release"
    parts = json.loads((output / "release-parts.json").read_text(encoding="utf-8"))
    if arguments != [parts["version"]]:
        raise Refused("The images were built for version %s" % parts["version"])
    security = json.loads(Path(scan).read_text(encoding="utf-8")) if scan else {"scanned": False}
    older = [one for one in run("git", "tag", "--merged", parts["commit"], "--list", "v*", "--sort=-version:refname",
                                cwd=str(ROOT)).stdout.split() if one != "v" + parts["version"]]
    notes = run("git", "log", "--no-merges", "--format=%s",
                *(["%s..%s" % (older[0], parts["commit"])] if older else ["-50", parts["commit"]]), cwd=str(ROOT)).stdout.splitlines()
    manifest = create_manifest(security=security, notes=notes[:200], files=release_files(), **parts)
    bundle = output / ("payengine-%s.tar.gz" % parts["version"])
    write_bundle(manifest, bundle)
    say("Created %s" % bundle)


# ---------------------------------------------------------------------------------------------- the prepared releases
def read_text(name):
    file = RELEASES / name
    return file.read_text(encoding="utf-8").strip() if file.exists() else None


def installed(version):
    """The manifest of a prepared release. Its files are compared again, because they decide what is started."""
    if not VERSION.match(version or ""):
        raise Refused("\"%s\" is not a version" % version)
    folder = RELEASES / version
    if not (folder / "release.json").exists():
        raise Refused("Release %s is not prepared. Known: %s" % (version, ", ".join(known()) or "none"))
    manifest = check_manifest(json.loads((folder / "release.json").read_text(encoding="utf-8")), setting("RELEASE_REGISTRY"))
    if manifest["version"] != version:
        raise Refused("The folder of release %s contains release %s" % (version, manifest["version"]))
    for name, digest in manifest["files"].items():
        file = folder / "files" / name
        if not file.is_file() or checksum(file) != digest:
            raise Refused("%s of release %s was changed or is missing. Prepare it again from its bundle" % (name, version))
    if (folder / "images.env").read_text(encoding="utf-8") != image_settings(manifest):
        raise Refused("images.env of release %s was changed. Prepare it again from its bundle" % version)
    return manifest


def known():
    def order(version):
        numbers, _, rest = version.partition("-")
        return [int(one) for one in numbers.split(".")], not rest, rest
    return sorted((one.parent.name for one in RELEASES.glob("*/release.json") if VERSION.match(one.parent.name)), key=order)


def reference(manifest, image):
    return "%s/%s@%s" % (manifest["registry"], image, manifest["images"][image])


def image_settings(manifest):
    lines = ["# Written by release.sh. The exact images of release %s" % manifest["version"]]
    return "\n".join(lines + ["IMAGE_%s=%s" % (one.upper().replace("-", "_"), reference(manifest, one)) for one in IMAGES]) + "\n"


def script(version):
    return RELEASES / version / "files/scripts/deploy-local.sh"


def record(action, version, result, started, **more):
    entry = {"time": now(), "action": action, "version": version, "result": result, "seconds": round(time.time() - started)}
    entry.update({key: value for key, value in more.items() if value is not None})
    with open(str(HOME / "history.jsonl"), "a", encoding="utf-8") as file:
        file.write(json.dumps(entry, sort_keys=True) + "\n")


# ---------------------------------------------------------------------------------------------- checks before a change
def check_docker(manifest):
    found = run("docker", "info", "--format", "{{json .}}", check=False)
    if found.returncode:
        raise Refused("Docker does not answer")
    about = json.loads(found.stdout)
    platform = PLATFORM.get(about.get("Architecture"), about.get("Architecture"))
    if platform not in manifest["platforms"]:
        raise Refused("The release has no images for %s" % platform)
    memory = about.get("MemTotal", 0) // 1048576
    if memory < MEMORY:
        raise Refused("Docker has %d MB of memory, and PayEngine needs %d MB" % (memory, MEMORY))
    if run("docker", "compose", "version", check=False).returncode:
        raise Refused("Docker Compose is missing")


def check_settings(version, other=None):
    """The "other" is the release that runs now: after a return to an older one, its additional settings may remain."""
    environment = {**os.environ, "DEPLOY_HOME": str(HOME)}
    if other:
        environment["NEWER_SETTINGS"] = str(RELEASES / other / "files/.env.deploy.example")
    done = run(script(version), "check", check=False, env=environment)
    if done.returncode:
        raise Refused("The settings do not fit to release %s:\n%s\nMissing settings and secrets are added by: %s init" % (
            version, done.stderr.strip(), script(version)))


def check_images(manifest):
    """Downloads what is missing. The digest proves the content, and the labels prove that nobody mixed two releases."""
    for name in IMAGES:
        image = reference(manifest, name)
        if run("docker", "image", "inspect", image, check=False).returncode:
            done = run("docker", "pull", "--quiet", image, check=False)
            if done.returncode:
                raise Refused("The image %s cannot be downloaded: %s" % (image, done.stderr.strip()[-300:]))
        labels = json.loads(run("docker", "image", "inspect", "--format", "{{json .Config.Labels}}", image).stdout) or {}
        found = labels.get("org.opencontainers.image.version"), labels.get("org.opencontainers.image.revision")
        if found != (manifest["version"], manifest["commit"]):
            raise Refused("The image %s belongs to version %s of commit %s, and not to this release" % ((name,) + found))


def compare_databases(manifest, versions):
    """Returns the databases that would be migrated. Refuses a release that does not know the tables as they are now."""
    migrations = []
    for database, actual in sorted(versions.items()):
        wanted = manifest["databases"][database]["version"]
        if actual < wanted:
            migrations.append("%s from %d to %d" % (database, actual, wanted))
        elif actual > wanted:
            # Only a release that brought this version of the tables can say who else understands them.
            oldest = {one["databases"][database]["oldestCompatible"] for one in map(installed, known())
                      if one["databases"][database]["version"] == actual}
            if not oldest:
                raise Refused("%s has version %d, which no prepared release describes. It is unknown whether release %s "
                              "can work with it" % (database, actual, manifest["version"]))
            if wanted < max(oldest):
                raise Refused("%s has version %d, which works only with releases for version %d or newer. Release %s is "
                              "for version %d. Returning to an older program does not return the database: see \"When "
                              "an automatic return is refused\" in docs/deployment/rollback.md" % (
                                  database, actual, max(oldest), manifest["version"], wanted))
    return migrations


def databases_now():
    """The versions of the running databases. A deployment that was never started has none."""
    postgres = container("postgres")
    if postgres:
        return schema_versions(postgres)
    volume = "%s_postgres-data" % setting("DEPLOY_PROJECT")
    if run("docker", "volume", "inspect", volume, check=False).returncode == 0:
        raise Refused("The database of this deployment exists, but it is stopped, so its version is unknown. Start it "
                      "with: ./scripts/deploy-local.sh compose up --detach --wait postgres")
    return {name: 0 for name in DATABASES}


# ---------------------------------------------------------------------------------------------- replacing a version
def monitoring_profile():
    found = run("docker", "ps", "--filter", "label=com.docker.compose.project=%s-monitoring" % setting("DEPLOY_PROJECT"),
                "--format", "{{.Label \"com.docker.compose.service\"}}").stdout.split()
    return ["full"] if "loki" in found else ["monitoring"] if "prometheus" in found else []


def stop_application(version):
    """Databases, Kafka and Redis continue. Each service finishes its requests first."""
    compose("stop", "web", script=script(version))
    compose("stop", *sorted(PORTS), script=script(version))


def start_and_verify(version, monitoring, smoke=True):
    deploy("start", *monitoring, script=script(version))
    deploy("verify", script=script(version))
    if not smoke:
        return "not done"
    done = deploy("smoke", script=script(version), check=False)
    if done.returncode == 3:
        # Visitors use every workspace, which is no fault of the release.
        say("The demo is used by as many visitors as it allows, so nothing could be tried out")
        return "no free workspace"
    if done.returncode:
        raise AssertionError("The smoke test failed:\n%s" % (done.stdout + done.stderr)[-1500:])
    return "passed"


def explain(version):
    """What is needed to find the reason, without the settings or secrets."""
    say(compose("ps", "--all", "--format", "table {{.Service}}\t{{.Status}}", script=script(version), check=False))
    states = json.loads(run("docker", "inspect", *(run(
        "docker", "ps", "--all", "--quiet", "--filter", "label=com.docker.compose.project=" + setting("DEPLOY_PROJECT")).stdout.split())).stdout)
    for one in states:
        name = one["Config"]["Labels"]["com.docker.compose.service"]
        if name in IMAGES and one["State"].get("Health", {}).get("Status") != "healthy" and one["State"]["Status"] != "created":
            say("The last lines of %s:\n%s" % (name, run("docker", "logs", "--tail", "15", one["Id"], check=False).stdout[-3000:]))
            break


def replace(action, version, dry_run):
    started = time.time()
    manifest = installed(version)
    current, before = read_text("current"), read_text("previous")
    check_docker(manifest)
    check_settings(version, current)
    check_space(SPACE, "a deployment")
    versions = databases_now()
    migrations = compare_databases(manifest, versions)
    check_images(manifest)
    say("Release %s, commit %s, is complete and fits to the settings and databases" % (version, manifest["commit"][:12]))
    say("Running now: %s" % (current or ("a version that was not deployed as a release" if container("web") else "nothing")))
    say("Migrations: %s" % (", ".join(migrations) or "none"))
    if dry_run:
        say("This was only a check. Nothing was changed")
        return 0

    from backup import create, publish
    monitoring = monitoring_profile()
    backup = None
    say("Stopping the application. Visitors cannot use it until the new version has started")
    interrupted = time.time()
    try:
        stop_application(version)
        if migrations and any(versions.values()):
            backup = create("before-%s" % version, running=False).name
        # Both before the start, so that even after a crash it is known where to return to.
        if current and current != version:
            write(RELEASES / "previous", current + "\n")
        write(RELEASES / "current", version + "\n")
        smoke = start_and_verify(version, monitoring)
    except (AssertionError, Refused, KeyboardInterrupt) as problem:
        say("Release %s does not work: %s\n" % (version, str(problem)[-2500:]))
        explain(version)
        record(action, version, "failed", started, previous=current, backup=backup, migrations=migrations or None)
        return recover(version, current, before, monitoring, started)
    publish()
    seconds = round(time.time() - interrupted)
    record(action, version, "succeeded", started, previous=current, backup=backup, interruption=seconds, smoke=smoke,
           migrations=migrations or None)
    say("Release %s runs. The interruption took %d seconds. Smoke test: %s" % (version, seconds, smoke))
    return 0


def recover(failed, previous, before, monitoring, started):
    """Returns to the release that worked, if that is certainly safe. No database is ever changed here."""
    manual = ("Nothing was deleted, and no database was returned to an older state. What to do is in "
              "docs/deployment/rollback.md")
    if not previous or previous == failed:
        stop_application(failed)
        say("There is no earlier release to return to, so the application stays stopped. " + manual)
        return 1
    try:
        manifest = installed(previous)
        compare_databases(manifest, schema_versions(container("postgres") or "no database is running"))
        check_images(manifest)
        check_settings(previous, failed)
    except (Refused, AssertionError) as problem:
        stop_application(failed)
        record("recover", previous, "refused", started)
        say("Release %s cannot return automatically: %s\nThe application stays stopped. %s" % (previous, problem, manual))
        return 2
    say("Returning to release %s" % previous)
    try:
        stop_application(failed)
        write(RELEASES / "current", previous + "\n")
        if before:
            write(RELEASES / "previous", before + "\n")
        start_and_verify(previous, monitoring, smoke=False)
    except AssertionError as problem:
        record("recover", previous, "failed", started)
        say("Release %s does not start either: %s\n%s" % (previous, str(problem)[-1500:], manual))
        return 2
    record("recover", previous, "succeeded", started)
    say("Release %s runs again. Release %s was not deployed" % (previous, failed))
    return 1


# ---------------------------------------------------------------------------------------------- the commands
def one(arguments, what):
    if len(arguments) != 1:
        raise Refused(what)
    return arguments[0]


def describe(manifest):
    say("Release %s, commit %s, built %s" % (manifest["version"], manifest["commit"], manifest["built"]))
    say("Platforms: %s" % ", ".join(manifest["platforms"]))
    for name in IMAGES:
        say("  " + reference(manifest, name))
    say("Databases: %s" % ", ".join("%s %d (programs from %d)" % (name, one["version"], one["oldestCompatible"])
                                    for name, one in sorted(manifest["databases"].items())))
    say("Search for vulnerabilities: %s" % json.dumps(manifest["security"], sort_keys=True))


def validate(arguments):
    manifest, _ = read_bundle(one(arguments, "Which bundle?"))
    describe(manifest)
    say("The bundle is complete and unchanged")


def prepare(arguments):
    manifest, contents = read_bundle(one(arguments, "Which bundle?"))
    version, folder = manifest["version"], RELEASES / manifest["version"]
    HOME.mkdir(mode=0o700, exist_ok=True)
    with lock("prepare %s" % version):
        text = json.dumps(manifest, indent=2, sort_keys=True) + "\n"
        if (folder / "release.json").exists() and (folder / "release.json").read_text(encoding="utf-8") != text:
            raise Refused("Another release %s is already prepared. A version never changes: build it with a new one" % version)
        for name, (content, mode) in contents.items():
            file = folder / "files" / name
            file.parent.mkdir(parents=True, exist_ok=True)
            # Programs in containers have other users. The folder of the deployment keeps everybody else out.
            for parent in [file.parent] + [one for one in file.parents if folder in one.parents]:
                parent.chmod(0o755)
            if file.exists():
                file.chmod(0o644)
            file.write_bytes(content)
            file.chmod(mode)
        write(folder / "images.env", image_settings(manifest))
        write(folder / "release.json", text)
        describe(manifest)
        if not (HOME / "settings.env").exists():
            say("The files are prepared. This deployment has no settings yet: run %s init, look at %s, and prepare "
                "the release again" % (script(version), HOME / "settings.env"))
            return 0
        check_manifest(manifest, setting("RELEASE_REGISTRY"))
        check_docker(manifest)
        check_space(SPACE, "a release")
        check_images(manifest)
        compose("pull", "--quiet", "postgres", "kafka", "redis", script=script(version))
    say("Release %s is ready. Nothing that runs was changed. Next: deploy %s" % (version, version))


def deploy_command(arguments):
    dry_run = "--dry-run" in arguments
    version = one([value for value in arguments if value != "--dry-run"], "Which version? See: status")
    with lock("deploy %s" % version):
        return replace("deploy", version, dry_run)


def rollback(arguments):
    dry_run = "--dry-run" in arguments
    rest = [value for value in arguments if value != "--dry-run"]
    version = one(rest, "Only one version") if rest else read_text("previous")
    if not version:
        raise Refused("There is no earlier release")
    if version == read_text("current"):
        raise Refused("Release %s is the running one" % version)
    with lock("rollback to %s" % version):
        worked = [json.loads(line) for line in (HOME / "history.jsonl").read_text(encoding="utf-8").splitlines()] \
            if (HOME / "history.jsonl").exists() else []
        if not any(entry["version"] == version and entry["result"] == "succeeded" for entry in worked):
            raise Refused("Release %s has never run here successfully" % version)
        return replace("rollback", version, dry_run)


def verify(arguments):
    version = read_text("current")
    if not version:
        raise Refused("No release is deployed. ./scripts/deploy-local.sh verify checks a version that was built here")
    installed(version)
    say(deploy("verify", script=script(version)).stdout)
    done = deploy("smoke", script=script(version), check=False)
    say((done.stdout + done.stderr).strip())
    return 0 if done.returncode == 3 else done.returncode


def status(arguments):
    current, previous = read_text("current"), read_text("previous")
    say("Deployment: %s" % HOME)
    say("Running: %s" % (current or "no release"))
    for version in known():
        say("  %-16s%s" % (version, " running" if version == current else " previous" if version == previous else ""))
    postgres = container("postgres") if (HOME / "settings.env").exists() else None
    if postgres:
        say("Databases: %s" % ", ".join("%s %d" % pair for pair in sorted(schema_versions(postgres).items())))


def history(arguments):
    file = HOME / "history.jsonl"
    for line in file.read_text(encoding="utf-8").splitlines() if file.exists() else []:
        entry = json.loads(line)
        more = ["%s %s" % (key, entry[key] if not isinstance(entry[key], list) else ", ".join(entry[key]))
                for key in ("previous", "migrations", "backup", "interruption", "smoke") if key in entry]
        say("%(time)s  %(action)-9s %(version)-14s %(result)-10s %(seconds)4d s" % entry + ("  " + "; ".join(more) if more else ""))


if __name__ == "__main__":
    main({"build": build, "package": package, "validate": validate, "prepare": prepare, "deploy": deploy_command,
          "rollback": rollback, "verify": verify, "status": status, "history": history}, __doc__)
