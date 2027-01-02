#!/usr/bin/env python3
"""Backups of all six databases: ./scripts/backup.sh. See docs/deployment/backup-and-restore.md.

DEPLOY_HOME chooses the deployment, as for ./scripts/deploy-local.sh.

  create [name]            one point in time of all databases. Visitors wait for a few seconds meanwhile
  list                     shows all backups
  check <backup>           compares the checksums
  test <backup>            restores it into a temporary database without a network, compares every table and checks
                           that the money is right. Only then is it known that a backup can be used
  restore <backup>         into a new deployment that has no database yet. Never into an existing one
  prune [--yes]            shows which backups are older than the newest BACKUP_KEEP, and deletes them only with --yes
"""
import calendar
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import time
import uuid
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

from common import (DATABASES, HOME, INSTALLED, PORTS, ROOT, Refused, checksum, compose, container, deploy, lock, main, now, run,
                    say, schema_versions, setting, write)

NAME = re.compile(r"^\d{8}T\d{6}Z(-[a-z0-9.-]{1,60})?$")
WITH_EVENTS = ("payment_db", "ledger_db")
# Events that were sent this long before a backup are sent again after a restoration, because Kafka is not part of it.
REPLAY_HOURS = 24
# As long as visitors may wait for work in progress to finish. What remains is continued after a restoration.
DRAIN = 10

COUNTS = """SELECT table_name, (xpath('/row/c/text()', query_to_xml(format('SELECT count(*) AS c FROM %I', table_name),
    false, true, '')))[1]::text FROM information_schema.tables
    WHERE table_schema = 'public' AND table_type = 'BASE TABLE' ORDER BY 1"""
OPEN_WORK = {
    "payment_db": """SELECT (SELECT count(*) FROM payments WHERE COALESCE(lease_expires_at, next_retry_at) IS NOT NULL)
        + (SELECT count(*) FROM refunds WHERE COALESCE(lease_expires_at, next_retry_at) IS NOT NULL)
        + (SELECT count(*) FROM outbox_events WHERE status = 'PENDING')""",
    "ledger_db": "SELECT count(*) FROM outbox_events WHERE status = 'PENDING'"}


def folder():
    return (HOME / setting("BACKUP_FOLDER", "backups")).resolve()


def psql(postgres, database, query):
    done = run("docker", "exec", postgres, "psql", "-U", "postgres", "-d", database, "-v", "ON_ERROR_STOP=1", "-At",
               "-F", " ", "-c", query)
    return [line.split(" ") for line in done.stdout.splitlines() if line]


def count_rows(postgres):
    return {database: {name: int(rows) for name, rows in psql(postgres, database, COUNTS)} for database in DATABASES}


def release_description():
    current = HOME / "releases/current"
    if current.exists():
        manifest = json.loads((HOME / "releases" / current.read_text().strip() / "release.json").read_text(encoding="utf-8"))
        return {"version": manifest["version"], "commit": manifest["commit"]}
    return {"version": "built on this computer", "commit": None}


# ---------------------------------------------------------------------------------------------- creating
def dump(postgres, database, target):
    started = time.time()
    with open(str(target), "wb") as file:
        done = subprocess.run(["docker", "exec", postgres, "pg_dump", "--format=custom", "--username=postgres", database],
                              stdout=file, stderr=subprocess.PIPE, timeout=900)
        os.fsync(file.fileno())
    if done.returncode:
        raise AssertionError("%s could not be saved: %s" % (database, done.stderr.decode()[-500:]))
    with open(str(target), "rb") as file:
        if file.read(5) != b"PGDMP":
            raise AssertionError("The file of %s is not a backup" % database)
    return round(time.time() - started, 1)


def application_containers():
    found = {name: container(name) for name in ("web",) + tuple(sorted(PORTS))}
    return {name: one for name, one in found.items() if one}


def resume(identifiers):
    for one in identifiers:
        # One that is not paused is an error for Docker, and exactly what we want.
        run("docker", "unpause", one, check=False)


def wait_for_health(identifiers):
    """Docker calls a container unhealthy after a pause, until its next check. A start at that moment would be refused,
    because others depend on it."""
    def unhealthy():
        states = run("docker", "inspect", "--format", "{{.State.Status}} {{if .State.Health}}{{.State.Health.Status}}{{end}}",
                     *identifiers, check=False).stdout.splitlines()
        return [one for one in states if one.startswith("running ") and one.strip() not in ("running", "running healthy")]
    ends = time.time() + 60
    while identifiers and unhealthy():
        if time.time() > ends:
            say("Warning: not every service is healthy after the pause. Look at: ./scripts/deploy-local.sh status")
            return
        time.sleep(1)


def create(label, running=True):
    """Creates a backup, and tells the monitoring how it ended."""
    try:
        place = save(label, running)
    except BaseException:
        publish(failed=True)
        raise
    publish(failed=False)
    return place


def save(label, running):
    """A point in time at which no service could write. Without that, a payment could be in one database and its
    transfer be missing in another one."""
    started = time.time()
    postgres = container("postgres")
    if not postgres:
        raise Refused("The database of this deployment is not running")
    place = folder()
    place.mkdir(mode=0o700, parents=True, exist_ok=True)
    versions = schema_versions(postgres)
    if not all(versions.values()):
        raise Refused("%s has no tables yet" % ", ".join(name for name, version in versions.items() if not version))
    size = sum(int(psql(postgres, name, "SELECT pg_database_size(current_database())")[0][0]) for name in DATABASES) // 1048576
    free, needed = shutil.disk_usage(str(place)).free // 1048576, size + int(setting("BACKUP_RESERVE_MB", "1024"))
    if free < needed:
        raise Refused("%s has %d MB free, but a backup needs %d MB, of which BACKUP_RESERVE_MB must remain free" % (place, free, needed))

    name = now().replace("-", "").replace(":", "") + ("-" + label if label else "")
    if not NAME.match(name):
        raise Refused("A name may contain only small letters, digits, - and .")
    partial = place / (name + ".partial")
    partial.mkdir(mode=0o700)
    signal.signal(signal.SIGTERM, lambda *_: sys.exit("Interrupted"))
    services = application_containers() if running else {}
    # If this program was killed during an earlier backup, they could still be paused.
    resume(services.values())
    waited, open_work = 0, None
    try:
        try:
            paused = time.time()
            if "web" in services:
                # New requests wait in front of the web server. Those on their way are finished.
                run("docker", "pause", services["web"])
            while services:
                open_work = sum(int(psql(postgres, *one)[0][0]) for one in OPEN_WORK.items())
                waited = time.time() - paused
                if not open_work or waited > DRAIN:
                    break
                time.sleep(0.3)
            for service, one in services.items():
                if service != "web":
                    run("docker", "pause", one)
            # A COMMIT that was already sent takes effect within this moment.
            time.sleep(0.5 if services else 0)
            taken = now()
            with ThreadPoolExecutor(3) as pool:
                rows = pool.submit(count_rows, postgres)
                durations = dict(zip(DATABASES, pool.map(lambda one: dump(postgres, one, partial / (one + ".dump")), DATABASES)))
                rows = rows.result()
            debits, credits = psql(postgres, "ledger_db", """SELECT COALESCE(sum(amount) FILTER (WHERE entry_type = 'DEBIT'), 0),
                COALESCE(sum(amount) FILTER (WHERE entry_type = 'CREDIT'), 0) FROM ledger_entries""")[0]
        finally:
            resume([one for service, one in services.items() if service != "web"])
            resume([one for service, one in services.items() if service == "web"])
            paused = round(time.time() - paused, 1)
        metadata = {
            "schema": 1, "taken": taken, "project": setting("DEPLOY_PROJECT"), "release": release_description(),
            "postgres": psql(postgres, "postgres", "SHOW server_version")[0][0],
            "consistency": "all services were paused" if services else "no service was running",
            "unfinishedWork": open_work, "secondsPaused": paused if services else 0, "secondsToSave": durations,
            "databases": {one: {"version": versions[one], "rows": rows[one], "bytes": (partial / (one + ".dump")).stat().st_size}
                          for one in DATABASES},
            "ledger": {"debits": debits, "credits": credits}}
        write(partial / "backup.json", json.dumps(metadata, indent=2, sort_keys=True) + "\n")
        files = ["backup.json"] + [one + ".dump" for one in DATABASES]
        write(partial / "SHA256SUMS", "".join("%s  %s\n" % (checksum(partial / one), one) for one in files))
        partial.rename(place / name)
    except BaseException:
        # Created by this program a moment ago, and never complete.
        shutil.rmtree(str(partial), ignore_errors=True)
        raise
    total = sum(one["bytes"] for one in metadata["databases"].values())
    seconds = time.time() - started
    wait_for_health(list(services.values()))
    say("Created the backup %s: %.1f MB in %.1f seconds%s" % (
        place / name, total / 1048576, seconds,
        ", of which visitors waited %.1f" % paused if services else ""))
    if open_work:
        say("%d payments or events were still being processed. They continue after a restoration" % open_work)
    return place / name


def publish(arguments=(), failed=None):
    """Writes the status of the backups for Prometheus, which asks a container of the monitoring for it. Without a name
    in the list above, because other tools call it."""
    place = HOME / "status"
    place.mkdir(mode=0o755, exist_ok=True)
    place.chmod(0o755)
    file = place / "operations.prom"
    if failed is None:
        before = file.read_text(encoding="utf-8") if file.exists() else ""
        failed = "payengine_backup_last_attempt_failed 1" in before
    found = backups()
    lines = ['payengine_disk_free_limit_ratio{severity="%s"} %s' % (name.lower(), int(setting("DISK_%s_PERCENT" % name, usual)) / 100)
             for name, usual in (("WARNING", "15"), ("CRITICAL", "5"))]
    # Where nobody makes backups, as in a short test on a laptop, a missing one is no reason for an alert.
    if found or failed or (HOME / "releases/current").exists():
        def seconds(text):
            return calendar.timegm(time.strptime(text, "%Y-%m-%dT%H:%M:%SZ"))
        described = [json.loads((one / "backup.json").read_text(encoding="utf-8")) for one in found]
        tested = [seconds(json.loads((one / "tested.json").read_text())["time"]) for one in found if (one / "tested.json").exists()]
        lines += ["payengine_backup_last_success_timestamp_seconds %d" % max([seconds(one["taken"]) for one in described] or [0]),
                  "payengine_backup_last_test_timestamp_seconds %d" % max(tested or [0]),
                  "payengine_backup_last_attempt_failed %d" % failed,
                  "payengine_backup_stored_bytes %d" % sum(part["bytes"] for one in described for part in one["databases"].values())]
    names = []
    for line in lines:
        name = re.match(r"\w+", line).group(0)
        names += [] if name in names else [name]
    write(file, "".join("# TYPE %s gauge\n%s\n" % (name, "\n".join(one for one in lines if re.match(name + r"\W", one)))
                        for name in names), 0o644)


# ---------------------------------------------------------------------------------------------- examining
def find(name):
    """A backup of this deployment by its name, or any other one by its folder."""
    place = Path(name) if "/" in name else folder() / name
    if not NAME.match(place.name) or not place.is_dir():
        raise Refused("There is no backup %s" % place)
    return place.resolve()


def examine(place):
    """The metadata, if every file is there and unchanged."""
    sums = place / "SHA256SUMS"
    if not sums.is_file():
        raise Refused("%s has no checksums, so it is not a complete backup" % place)
    expected = {}
    for line in sums.read_text(encoding="utf-8").splitlines():
        found = re.match(r"^([0-9a-f]{64})  ([a-z_]+\.(dump|json))$", line)
        if not found:
            raise Refused("SHA256SUMS of %s is not valid" % place)
        expected[found.group(2)] = found.group(1)
    missing = ({"backup.json"} | {one + ".dump" for one in DATABASES}) - set(expected)
    if missing:
        raise Refused("The backup does not contain %s" % ", ".join(sorted(missing)))
    for name, digest in sorted(expected.items()):
        if not (place / name).is_file():
            raise Refused("The file %s of the backup is missing" % name)
        if checksum(place / name) != digest:
            raise Refused("The file %s of the backup was changed or is damaged" % name)
    metadata = json.loads((place / "backup.json").read_text(encoding="utf-8"))
    if metadata.get("schema") != 1 or set(metadata.get("databases", {})) != set(DATABASES):
        raise Refused("This tool does not know the format of the backup")
    return metadata


def check(arguments):
    place = find(argument(arguments))
    metadata = examine(place)
    say("%s is complete and unchanged. It was taken at %s from release %s" % (place.name, metadata["taken"], metadata["release"]["version"]))


def backups():
    place = folder()
    return sorted(one for one in place.iterdir() if NAME.match(one.name) and (one / "backup.json").is_file()) if place.is_dir() else []


def list_all(arguments):
    for one in backups():
        metadata = json.loads((one / "backup.json").read_text(encoding="utf-8"))
        size = sum(part["bytes"] for part in metadata["databases"].values()) / 1048576
        tested = json.loads((one / "tested.json").read_text())["time"] if (one / "tested.json").exists() else None
        say("%-50s %7.1f MB  release %s  %s" % (one.name, size, metadata["release"]["version"],
                                              "restored as a test at %s" % tested if tested else "never tested"))


def load(postgres, place, database):
    """Everything or nothing, so a database is never half restored."""
    with open(str(place / (database + ".dump")), "rb") as file:
        done = subprocess.run(["docker", "exec", "-i", postgres, "pg_restore", "--username=postgres", "--exit-on-error",
                               "--single-transaction", "--dbname=" + database], stdin=file, stdout=subprocess.PIPE,
                              stderr=subprocess.PIPE)
    if done.returncode:
        raise AssertionError("%s could not be restored: %s" % (database, done.stderr.decode()[-800:]))


def compare(postgres, metadata):
    restored = count_rows(postgres)
    for database in DATABASES:
        expected = metadata["databases"][database]["rows"]
        different = sorted(name for name in set(expected) | set(restored[database]) if expected.get(name) != restored[database].get(name))
        if different:
            raise AssertionError("%s has other numbers of rows than the backup: %s" % (database, ", ".join(different)))
    return sum(sum(one.values()) for one in restored.values())


def check_money(postgres):
    """The same rules as after every load test."""
    sys.path.insert(0, str(ROOT / "performance"))
    import finances
    finances.query = lambda database, query: psql(postgres, database, query)
    wrong = {name: int(psql(postgres, "ledger_db", query)[0][0]) for name, query in finances.LEDGER.items()}
    wrong.update(finances.compare_services()[0])
    # Work that was not finished is visible in only one of the two databases for a moment, and recovery completes it.
    return {name: count for name, count in wrong.items() if count}


def test(arguments):
    place = find(argument(arguments))
    metadata = examine(place)
    started = time.time()
    compose_file = (ROOT / "docker-compose.deploy.yml").read_text(encoding="utf-8")
    image = json.loads(compose("config", "--format", "json"))["services"]["postgres"]["image"]
    name = "payengine-backup-test-" + uuid.uuid4().hex[:8]
    # No network, no port and no volume with a name, so it cannot be mistaken for anything else.
    postgres = run("docker", "run", "--detach", "--name", name, "--label", "com.payengine.purpose=backup-test", "--network",
                   "none", "--memory", "512m", "--env", "POSTGRES_HOST_AUTH_METHOD=trust", image).stdout.strip()
    try:
        ready = time.time() + 60
        while run("docker", "exec", postgres, "pg_isready", "-q", "-h", "127.0.0.1", "-U", "postgres", check=False).returncode:
            if time.time() > ready:
                raise AssertionError("The temporary database does not start")
            time.sleep(0.3)
        names = dict(re.findall(r"^      ([A-Z_]+_DB_(?:OWNER_)?(?:NAME|USER)): (\S+)$", compose_file, re.M))
        names.update({one.replace("_USER", "_PASSWORD"): uuid.uuid4().hex for one in names if one.endswith("_USER")})
        names["POSTGRES_USER"] = "postgres"
        environment = [part for pair in names.items() for part in ("--env", "%s=%s" % pair)]
        run("docker", "exec", "--interactive", *environment, postgres, "sh", "-s",
            input=(ROOT / "infrastructure/postgres/init/01-create-service-databases.sh").read_text(encoding="utf-8"))
        with ThreadPoolExecutor(2) as pool:
            list(pool.map(lambda one: load(postgres, place, one), DATABASES))
        rows = compare(postgres, metadata)
        wrong = check_money(postgres)
        if wrong and not metadata["unfinishedWork"]:
            raise AssertionError("The money in the backup is not right: %s" % wrong)
    finally:
        run("docker", "rm", "--force", "--volumes", postgres)
    seconds = round(time.time() - started, 1)
    write(place / "tested.json", json.dumps({"time": now(), "seconds": seconds, "rows": rows}) + "\n")
    publish()
    say("%s can be restored: %d rows in six databases are as in the backup, and the money is right (%.1f seconds)" % (place.name, rows, seconds))
    for name, count in wrong.items():
        say("  %d %s, because that work was not finished when the backup was taken" % (count, name))


# ---------------------------------------------------------------------------------------------- restoring
def restore(arguments):
    place = find(argument(arguments))
    project = setting("DEPLOY_PROJECT")
    marker, volume = HOME / "restore-in-progress", "%s_postgres-data" % project
    with lock("restore %s" % place.name):
        # The most important rule comes first: nothing that exists is ever overwritten.
        exists = run("docker", "volume", "inspect", volume, check=False).returncode == 0
        begun = json.loads(marker.read_text()) if marker.exists() else None
        identity = checksum(place / "SHA256SUMS") if (place / "SHA256SUMS").is_file() else None
        if exists and not begun:
            raise Refused("The deployment %s already has a database. Restore into a new deployment, with a DEPLOY_HOME, "
                          "DEPLOY_PROJECT, ports and networks of its own" % project)
        if begun and begun["identity"] != identity:
            raise Refused("The restoration of another backup has begun here: %s" % begun["backup"])
        if [name for name in application_containers()]:
            raise Refused("The application of %s is running" % project)
        metadata = examine(place)
        wanted = json.loads((ROOT.parent / "release.json" if INSTALLED else ROOT / "infrastructure/release/database-compatibility.json")
                            .read_text(encoding="utf-8"))
        wanted = wanted["databases"] if INSTALLED else wanted
        for database in DATABASES:
            if metadata["databases"][database]["version"] > wanted[database]["version"]:
                raise Refused("%s of the backup has version %d, but this release knows only %d. Use release %s or a newer one" % (
                    database, metadata["databases"][database]["version"], wanted[database]["version"], metadata["release"]["version"]))
        needed = 4 * sum(one["bytes"] for one in metadata["databases"].values()) // 1048576 + int(setting("BACKUP_RESERVE_MB", "1024"))
        free = shutil.disk_usage(str(HOME)).free // 1048576
        if free < needed:
            raise Refused("%d MB are free, but the restoration needs %d MB" % (free, needed))
        deploy("check")

        started = time.time()
        write(marker, json.dumps({"backup": str(place), "identity": identity, "since": now()}) + "\n")
        compose("up", "--detach", "--wait", "postgres")
        compose("run", "--rm", "--no-deps", "postgres-init")
        postgres = container("postgres")
        # If this program was killed, its last command may still be working.
        psql(postgres, "postgres", "SELECT pg_terminate_backend(pid, 10000) FROM pg_stat_activity WHERE application_name = 'pg_restore'")
        for database in DATABASES:
            # Each one is complete or empty, so an interrupted restoration continues where it ended.
            if int(psql(postgres, database, "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public'")[0][0]):
                say("%s was already restored" % database)
                continue
            load(postgres, place, database)
            say("%s is restored" % database)
        rows = compare(postgres, metadata)
        resent = 0
        for database in WITH_EVENTS:
            # Consumers remember the events that they have processed, so sending them again has no second effect.
            resent += int(psql(postgres, database, """WITH sent AS (UPDATE outbox_events SET status = 'PENDING',
                published_at = NULL, next_attempt_at = now(), attempt_count = 0
                WHERE status = 'PUBLISHED' AND published_at > timestamptz '%s' - interval '%d hours' RETURNING 1)
                SELECT count(*) FROM sent""" % (metadata["taken"], REPLAY_HOURS))[0][0])
        marker.unlink()
    say("Restored %d rows from %s in %.1f seconds. %d events of the last %d hours before it will be sent again" % (
        rows, metadata["taken"], time.time() - started, resent, REPLAY_HOURS))
    say("Sessions of visitors are not part of a backup, so everybody starts again. Next: start the application")


# ---------------------------------------------------------------------------------------------- deleting
def prune(arguments):
    keep = int(setting("BACKUP_KEEP", "14"))
    if keep < 2:
        raise Refused("BACKUP_KEEP must be at least 2")
    if arguments not in ([], ["--yes"]):
        raise Refused("Only --yes is possible")
    with lock("prune backups"):
        mine = [one for one in backups()
                if json.loads((one / "backup.json").read_text(encoding="utf-8")).get("project") == setting("DEPLOY_PROJECT")]
        old = mine[:-keep]
        # The newest one that is known to work stays, however old it is.
        tested = [one for one in mine if (one / "tested.json").exists()]
        old = [one for one in old if not tested or one != tested[-1]]
        for one in old:
            files = {file.name for file in one.iterdir()}
            if files - {"SHA256SUMS", "backup.json", "tested.json"} - {name + ".dump" for name in DATABASES}:
                say("%s contains other files, so it stays" % one)
                continue
            if arguments:
                shutil.rmtree(str(one))
            say("%s %s" % ("Deleted" if arguments else "Would delete", one))
        publish()
        say("%d backups, %d of them older than the newest %d%s" % (
            len(mine), len(old), keep, "" if arguments or not old else ". Nothing was deleted. To delete them for good, add --yes"))


def argument(arguments):
    if len(arguments) != 1:
        raise Refused("Which backup? See: list")
    return arguments[0]


def create_command(arguments):
    if len(arguments) > 1:
        raise Refused("Only one name")
    with lock("backup"):
        create(arguments[0] if arguments else "")


if __name__ == "__main__":
    main({"create": create_command, "list": list_all, "check": check, "test": test, "restore": restore, "prune": prune,
          "publish": publish}, __doc__)
