"""What the tools for releases, backups and tests share: one deployment, its settings and its containers.

Works with Python 3.7 and newer, and needs nothing that Python does not already contain.
"""
import contextlib
import fcntl
import hashlib
import json
import os
import shutil
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
# An installed release lies in <home>/releases/<version>/files.
INSTALLED = (ROOT.parent / "release.json").exists()
HOME = Path(os.environ.get("DEPLOY_HOME") or (ROOT.parents[2] if INSTALLED else ROOT / ".deploy")).resolve()
SCRIPT = ROOT / "scripts/deploy-local.sh"

PORTS = {"api-gateway": 8080, "account-service": 8081, "payment-service": 8082, "ledger-service": 8083,
         "fraud-service": 8084, "notification-service": 8085, "reconciliation-service": 8086}
DATABASES = ("account_db", "ledger_db", "payment_db", "fraud_db", "notification_db", "reconciliation_db")


class Refused(Exception):
    """Something is not as it must be. Nothing was changed, or the message says what was."""


def setting(name, default=None):
    file = HOME / "settings.env"
    lines = file.read_text(encoding="utf-8").splitlines() if file.exists() else []
    for line in reversed(lines):
        if line.startswith(name + "="):
            return line.split("=", 1)[1]
    if default is None:
        raise Refused("%s is missing in %s. Run ./scripts/deploy-local.sh init" % (name, file))
    return default


def secret(name):
    return (HOME / "secrets" / name).read_text()


def run(*command, check=True, **options):
    done = subprocess.run([str(part) for part in command], stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                          universal_newlines=True, **options)
    if check and done.returncode:
        raise AssertionError("%s failed:\n%s%s" % (" ".join(map(str, command[:6])), done.stdout[-1500:], done.stderr[-1500:]))
    return done


def deploy(*arguments, script=None, **options):
    return run(script or SCRIPT, *arguments, env={**os.environ, "DEPLOY_HOME": str(HOME)}, **options)


def compose(*arguments, **options):
    return deploy("compose", *arguments, **options).stdout


def sql(database, query, user="postgres", **options):
    """Rows as lists of texts. Runs inside the container, because PostgreSQL has no port outside."""
    found = compose("exec", "-T", "postgres", "psql", "-U", user, "-d", database, "-v", "ON_ERROR_STOP=1", "-At",
                    "-F", "\t", "-c", query, **options)
    return [line.split("\t") for line in found.splitlines() if line]


def number(database, query):
    return int(sql(database, query)[0][0])


def container(service, **options):
    """The ID of a container of this deployment, or nothing."""
    # Docker's labels, because Compose could only answer with valid settings.
    found = run("docker", "ps", "--quiet", "--filter", "label=com.docker.compose.project=" + setting("DEPLOY_PROJECT"),
                "--filter", "label=com.docker.compose.service=" + service, **options).stdout.split()
    return found[0] if found else None


def containers():
    """What Docker knows about every container of this deployment, by the name of its service."""
    ids = compose("ps", "--all", "--quiet").split()
    return {one["Config"]["Labels"]["com.docker.compose.service"]: one for one in json.loads(run("docker", "inspect", *ids).stdout)}


def wait_until(condition, seconds, what):
    """Returns how long it took."""
    started = time.time()
    while time.time() - started < seconds:
        if condition():
            return round(time.time() - started, 1)
        time.sleep(0.5)
    raise AssertionError("%s did not happen within %d seconds" % (what, seconds))


def schema_versions(postgres):
    """The newest migration in each database: 0 without any. A failed migration needs a person."""
    versions = {}
    for database in DATABASES:
        def ask(query):
            return run("docker", "exec", postgres, "psql", "-U", "postgres", "-d", database, "-v", "ON_ERROR_STOP=1",
                       "-At", "-c", query).stdout.strip()
        try:
            if ask("SELECT to_regclass('public.flyway_schema_history') IS NOT NULL") != "t":
                versions[database] = 0
                continue
            failed = ask("SELECT count(*) FROM flyway_schema_history WHERE NOT success")
            newest = ask("SELECT COALESCE(max(version::int), 0) FROM flyway_schema_history WHERE success AND version IS NOT NULL")
        except AssertionError as error:
            if 'database "%s" does not exist' % database in str(error):
                versions[database] = 0
                continue
            raise
        if failed != "0":
            raise Refused("A migration of %s has failed halfway. A person has to look at it first" % database)
        versions[database] = int(newest)
    return versions


def free_megabytes():
    """Where the deployment keeps its files, and where Docker keeps its volumes and images, if that can be seen."""
    places = {"the folder %s" % HOME: shutil.disk_usage(str(HOME)).free // 1048576}
    postgres = container("postgres", check=False)
    if postgres:
        found = run("docker", "exec", postgres, "df", "-Pk", "/var/lib/postgresql", check=False).stdout.splitlines()
        if len(found) > 1:
            places["the disk of Docker"] = int(found[-1].split()[3]) // 1024
    return places


def check_space(needed, purpose):
    for place, free in free_megabytes().items():
        if free < needed:
            raise Refused("%s has %d MB free, but %s needs %d MB. Nothing was changed" % (place, free, purpose, needed))


def checksum(file):
    digest = hashlib.sha256()
    with open(str(file), "rb") as content:
        for part in iter(lambda: content.read(1048576), b""):
            digest.update(part)
    return digest.hexdigest()


def now():
    return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())


def write(file, text, mode=0o600):
    """Either the old file or the complete new one exists, whatever happens."""
    new = file.with_name(file.name + ".new")
    # Private from the first moment
    with open(os.open(str(new), os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w", encoding="utf-8") as content:
        content.write(text)
        content.flush()
        os.fsync(content.fileno())
    os.chmod(str(new), mode)
    os.replace(str(new), str(file))


@contextlib.contextmanager
def lock(purpose):
    """Only one release, backup or restoration at a time. The lock ends with this program, even if it is killed."""
    if not HOME.is_dir():
        raise Refused("There is no deployment in %s" % HOME)
    with open(str(HOME / "lock"), "a+") as file:
        try:
            fcntl.flock(file, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError:
            file.seek(0)
            raise Refused("Another program is working on this deployment: %s" % (file.read().strip() or "unknown"))
        file.seek(0)
        file.truncate()
        file.write("%s since %s, process %d\n" % (purpose, now(), os.getpid()))
        file.flush()
        try:
            yield
        finally:
            file.truncate(0)


def say(text):
    print(text, flush=True)


def main(commands, usage):
    """Calls a command with the arguments. Expected problems are one sentence and not a Python error."""
    name, arguments = (sys.argv + [""])[1], sys.argv[2:]
    if name not in commands:
        print(usage.strip())
        sys.exit(0 if name in ("help", "--help") else 1)
    os.umask(0o077)
    try:
        sys.exit(commands[name](arguments) or 0)
    except Refused as problem:
        sys.exit("Refused: %s" % problem)
    except AssertionError as problem:
        sys.exit("Failed: %s" % problem)
    except KeyboardInterrupt:
        sys.exit("Interrupted")
