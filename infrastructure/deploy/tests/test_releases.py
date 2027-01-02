"""Deploys releases, returns to older ones and restores a backup, in deployments that exist only for this.

./scripts/test-deployment.sh releases starts a registry on this computer, builds the first release and calls this.
The others are made from its images: they have another version, and some an additional migration or a health check that
always fails. The numbers give the order, because each step continues with the records of the one before.
"""
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import threading
import time
import unittest
import uuid
from concurrent.futures import ThreadPoolExecutor
from decimal import Decimal
from pathlib import Path

HOME = Path(os.environ["DEPLOY_HOME"]).resolve()
if not HOME.name.startswith(".deploy-test"):
    raise SystemExit("These tests only accept a folder whose name begins with .deploy-test")

from deployment import DATABASES, DemoIsFull, ROOT, Visitor, containers, number, request, run, setting, sql, wait_until  # noqa: E402
from test_scenarios import check_finances, fingerprint, report, rows, unpublished  # noqa: E402

import release  # noqa: E402

FIRST = "0.1.0-test.1"
COMPATIBLE, UNHEALTHY = "0.1.1-test.1", "0.1.2-test.1"
INCOMPATIBLE, BROKEN_MIGRATION, REPAIRED = "0.2.0-test.1", "0.2.1-test.1", "0.2.2-test.1"
OUTPUT = ROOT / "target/release"
MIGRATIONS = {
    13: "ALTER TABLE payments ADD COLUMN release_test_note TEXT;",
    14: "ALTER TABLE payments RENAME COLUMN release_test_note TO release_test_remark;",
    15: "ALTER TABLE payments ADD COLUMN release_test_other TEXT;"}


def tool(name, *arguments, home=HOME, expect=0):
    started = time.time()
    done = run(ROOT / "scripts" / (name + ".sh"), *arguments, check=False, env={**os.environ, "DEPLOY_HOME": str(home)})
    text = done.stdout + done.stderr
    assert done.returncode == expect, "%s %s ended with %s:\n%s" % (name, " ".join(map(str, arguments)), done.returncode, text[-5000:])
    return text, round(time.time() - started, 1)


def make_release(version, schema=12, oldest=12, unhealthy=False):
    """Another version of the first release, with the same programs."""
    first, _ = release.read_bundle(OUTPUT / ("payengine-%s.tar.gz" % FIRST))
    images = {}
    folder = OUTPUT / version
    shutil.rmtree(str(folder), ignore_errors=True)
    (folder / "migration").mkdir(parents=True)
    for number_, statement in MIGRATIONS.items():
        if number_ <= schema:
            (folder / "migration" / ("V%d__release_test.sql" % number_)).write_text(statement + "\n")
    for name in release.IMAGES:
        lines = ["FROM " + release.reference(first, name), "LABEL org.opencontainers.image.version=" + version]
        if name == "payment-service" and schema > 12:
            lines += ["COPY migration /opt/migration",
                      "ENV SPRING_FLYWAY_LOCATIONS=classpath:db/migration,filesystem:/opt/migration"]
        if name == "payment-service" and unhealthy:
            lines += ["HEALTHCHECK --interval=2s --timeout=2s --retries=3 --start-period=0s CMD false"]
        (folder / "Dockerfile").write_text("\n".join(lines) + "\n")
        target = "%s/%s:%s" % (first["registry"], name, version)
        run("docker", "buildx", "build", "--quiet", "--provenance=false", "--push", "--tag", target, folder)
        found = json.loads(run("docker", "buildx", "imagetools", "inspect", target, "--format", "{{json .Manifest}}").stdout)
        images[name] = found["digest"]
    made = dict(first, version=version, images=images, built=release.now())
    made["databases"] = dict(first["databases"], payment_db={"version": schema, "oldestCompatible": oldest})
    bundle = OUTPUT / ("payengine-%s.tar.gz" % version)
    release.write_bundle(release.check_manifest(made), bundle)
    return bundle


INFRASTRUCTURE = {"kafka", "postgres", "redis"}


def running(names=set(release.IMAGES) - INFRASTRUCTURE):
    """The versions of the programs that run, from their images. Databases and Kafka continue when a release fails."""
    return {one["Config"]["Labels"]["org.opencontainers.image.version"] for name, one in containers().items()
            if name in names and one["State"]["Running"]}


def payment_schema():
    return number("payment_db", "SELECT max(version::int) FROM flyway_schema_history WHERE success")


class Releases(unittest.TestCase):
    visitor = None
    keys = {}

    def pay_and_refund(self):
        """A completed, a refunded, a held and a declined payment, each with a key that is used again later."""
        visitor = Visitor().launch()
        source, destination = visitor.checking[:2]
        keys = {}
        for amount, wanted in (("12.34", "COMPLETED"), ("23.45", "COMPLETED"), ("5000.00", "FRAUD_REVIEW")):
            key = str(uuid.uuid4())
            answer = visitor.pay(source, destination, amount, key)
            self.assertIn(answer.status, (200, 201, 202), answer.body)
            payment = answer.json()["id"]
            wait_until(lambda: visitor.status_of(payment) == wanted, 60, "The payment")
            keys[key] = (source, destination, amount, payment)
        self.assertEqual(visitor.pay(source, destination, "10000.00").code, "PAYMENT_DECLINED")
        refunded = list(keys.values())[1][3]
        self.assertLess(visitor.refund(refunded).status, 300)
        wait_until(lambda: visitor.status_of(refunded) == "REFUNDED", 60, "The refund")
        return visitor, keys

    def assert_known_payments_survive(self, before):
        """Every record of before is still there and unchanged."""
        gone = before - rows()
        self.assertEqual({one for one in gone if one[0] not in ("demo_workspaces", "account_balances")}, set())
        check_finances("--without-verification")

    def settled(self):
        wait_until(lambda: not unpublished(), 60, "Sending all events")
        return rows()

    def test_00_failed_build(self):
        """Scenario B: without a successful build, there is no release"""
        with tempfile.TemporaryDirectory() as place:
            clone = Path(place) / "clone"
            run("git", "clone", "--quiet", "--no-hardlinks", ROOT, clone)
            broken = clone / "libs/workspace/src/main/java/com/payengine/workspace/Broken.java"
            broken.write_text("package com.payengine.workspace; class Broken { int number = \"not a number\"; }\n")
            run("git", "add", "--all", cwd=str(clone))
            run("git", "-c", "user.name=Test", "-c", "user.email=test@example.invalid", "commit", "--quiet", "--message",
                "test: break the build", cwd=str(clone))
            environment = {**os.environ, "RELEASE_REGISTRY": setting("RELEASE_REGISTRY"), "RELEASE_PLATFORMS": "linux/amd64"}
            done = run(clone / "scripts/release.sh", "build", "0.1.9-test.1", check=False, env=environment)
            self.assertEqual(done.returncode, 1, done.stdout)
            self.assertIn("so there is no release 0.1.9-test.1", done.stderr)
            self.assertEqual(list((clone / "target/release").glob("*.tar.gz")), [])
            broken.write_text("package com.payengine.workspace;\n")
            done = run(clone / "scripts/release.sh", "build", "0.1.9-test.1", check=False, env=environment)
            self.assertIn("There are changes without a commit", done.stderr)
        report("A program that cannot be compiled, and changes without a commit, never become a release")

    def test_01_first_deployment(self):
        """Scenario I: a release is checked, prepared and deployed"""
        text, _ = tool("release", "validate", OUTPUT / ("payengine-%s.tar.gz" % FIRST))
        self.assertIn("complete and unchanged", text)
        self.assertEqual(len(re.findall(r"@sha256:[0-9a-f]{64}$", text, re.M)), len(release.IMAGES))
        tool("release", "prepare", OUTPUT / ("payengine-%s.tar.gz" % FIRST))
        text, _ = tool("release", "deploy", FIRST, "--dry-run")
        self.assertIn("Nothing was changed", text)
        self.assertEqual(run("docker", "ps", "--quiet", "--filter", "label=com.docker.compose.project=" + setting("DEPLOY_PROJECT")).stdout, "")
        text, seconds = tool("release", "deploy", FIRST)
        self.assertEqual(running(), {FIRST})
        report("The first deployment took %s seconds" % seconds)
        for name, one in containers().items():
            if name in release.IMAGES:
                self.assertRegex(one["Config"]["Image"], "@sha256:[0-9a-f]{64}$")
        found = containers()
        self.assertEqual(found["web"]["State"]["Health"]["Status"], "healthy")
        text, _ = tool("release", "status")
        self.assertIn("payment_db 12", text)
        Releases.visitor, Releases.keys = self.pay_and_refund()

    def test_02_update_with_a_compatible_migration(self):
        """Scenarios I and L: all records and request keys survive"""
        before = self.settled()
        tool("release", "prepare", make_release(COMPATIBLE, schema=13, oldest=12))
        self.assertEqual(running(), {FIRST})
        text, _ = tool("release", "deploy", COMPATIBLE)
        self.assertIn("Migrations: payment_db from 12 to 13", text)
        self.assertEqual((running(), running(INFRASTRUCTURE), payment_schema()), ({COMPATIBLE}, {COMPATIBLE}, 13))
        report(text.strip().splitlines()[-1])
        # The migration adds a column, which changes the text of a payment but no value.
        before = {one for one in before if one[0] != "payments"}
        self.assert_known_payments_survive(before)
        backups, _ = tool("backup", "list")
        self.assertIn("-before-%s" % COMPATIBLE, backups)
        remembered = {row[0]: row[1] for row in sql("payment_db", "SELECT idempotency_key, payment_id FROM payment_idempotency")}
        self.assertEqual({key: one[3] for key, one in Releases.keys.items()},
                         {key: remembered.get(key) for key in Releases.keys})
        # Redis was replaced, so the visitor starts again. Nobody gets into another workspace with an old cookie.
        self.assertEqual(Releases.visitor.get("/accounts").status, 401)
        report("The old session opens nothing. New visitors can pay")
        self.pay_and_refund()

    def test_03_rollback(self):
        """Scenario K: the older programs work with the newer tables"""
        before = self.settled()
        text, _ = tool("release", "rollback", "--dry-run")
        self.assertIn("Nothing was changed", text)
        self.assertEqual(running(), {COMPATIBLE})
        text, _ = tool("release", "rollback")
        report(text.strip().splitlines()[-1])
        self.assertEqual((running(), running(INFRASTRUCTURE), payment_schema()), ({FIRST}, {FIRST}, 13))
        self.assert_known_payments_survive(before)
        self.pay_and_refund()

    def test_04_unhealthy_release(self):
        """Scenario J: an unhealthy release is replaced by the one that worked"""
        before = self.settled()
        tool("release", "prepare", make_release(UNHEALTHY, unhealthy=True, schema=13, oldest=12))
        text, seconds = tool("release", "deploy", UNHEALTHY, expect=1)
        self.assertIn("Release %s runs again. Release %s was not deployed" % (FIRST, UNHEALTHY), text)
        self.assertEqual(running(), {FIRST})
        report("After %s seconds, including the attempt, the earlier release worked again" % seconds)
        self.assert_known_payments_survive(before)
        text, _ = tool("release", "history")
        report("History:\n" + text)
        self.assertRegex(text, r"deploy +%s +failed" % re.escape(UNHEALTHY))
        self.assertRegex(text, r"recover +%s +succeeded" % re.escape(FIRST))

    def test_05_refused_before_anything_changes(self):
        """Scenarios C and H: a missing image, a missing setting, and a second deployment at the same time"""
        before = {name: one["Id"] for name, one in containers().items()}
        manifest, _ = release.read_bundle(OUTPUT / ("payengine-%s.tar.gz" % FIRST))
        missing = dict(manifest, version="0.1.3-test.1",
                       images=dict(manifest["images"], **{release.IMAGES[0]: "sha256:" + "0" * 64}))
        bundle = OUTPUT / "missing.tar.gz"
        release.write_bundle(missing, bundle)
        self.assertIn("cannot be downloaded", tool("release", "prepare", bundle, expect=1)[0])
        # The images of another version, with a manifest that claims something else.
        mixed = dict(manifest, version="0.1.4-test.1")
        release.write_bundle(mixed, bundle)
        self.assertIn("belongs to version %s" % FIRST, tool("release", "prepare", bundle, expect=1)[0])
        self.assertIn("is not prepared", tool("release", "deploy", "9.9.9", expect=1)[0])
        self.assertIn("is not a version", tool("release", "deploy", "latest", expect=1)[0])

        settings = HOME / "settings.env"
        complete = settings.read_text()
        try:
            settings.write_text(re.sub(r"^PUBLIC_ORIGIN=.*\n", "", complete, flags=re.M))
            self.assertIn("PUBLIC_ORIGIN is missing", tool("release", "deploy", COMPATIBLE, expect=1)[0])
        finally:
            settings.write_text(complete)
        secret = HOME / "secrets/REDIS_PASSWORD"
        value = secret.read_text()
        try:
            secret.chmod(0o644)
            secret.write_text("changeme")
            text, _ = tool("release", "deploy", COMPATIBLE, expect=1)
            self.assertIn("REDIS_PASSWORD is not a random value", text)
            self.assertNotIn("changeme", text)
        finally:
            secret.write_text(value)
            secret.chmod(0o444)
        with release.lock("a test"):
            self.assertIn("Another program is working", tool("release", "deploy", COMPATIBLE, expect=1)[0])
        self.assertEqual({name: one["Id"] for name, one in containers().items()}, before)

    def test_05_visitors_behind_another_proxy(self):
        """Scenario U: only with FRONT_PROXY=host may a proxy of this computer say which address a visitor has"""
        def remaining():
            return [int(request("GET", "/api/v1/demo/sessions/current", headers={
                "X-Forwarded-For": "203.0.113.%d" % one}).headers["X-RateLimit-Remaining"]) for one in range(1, 4)]
        settings = HOME / "settings.env"
        before = settings.read_text()
        one_address = remaining()
        self.assertEqual(one_address, sorted(one_address, reverse=True))
        self.assertLess(one_address[2], one_address[0])
        try:
            changed = re.sub("^FRONT_PROXY=.*$", "FRONT_PROXY=host", before, flags=re.M)
            settings.write_text(re.sub("^DEMO_MAX_ACTIVE=.*$", "DEMO_MAX_ACTIVE=1", changed, flags=re.M))
            run(ROOT / "scripts/deploy-local.sh", "start", env={**os.environ, "DEPLOY_HOME": str(HOME)})
            several = remaining()
            self.assertEqual(len(set(several)), 1, several)
            self.assertGreater(several[0], one_address[2])
            # Scenario T: the earlier visitors of these tests already use the only place.
            with self.assertRaises(DemoIsFull) as full:
                Visitor().launch()
            self.assertEqual(str(full.exception), "DEMO_CAPACITY_REACHED")
        finally:
            settings.write_text(before)
            run(ROOT / "scripts/deploy-local.sh", "start", env={**os.environ, "DEPLOY_HOME": str(HOME)})
        again = remaining()
        self.assertLess(again[2], again[0])
        report("The addresses of a proxy count only if the settings name it, and a full demo refuses visitors")

    def test_05_server_defaults_and_a_flood(self):
        """Scenario T: a server allows less, and one visitor cannot keep the others from paying"""
        with tempfile.TemporaryDirectory() as place:
            home = Path(place) / ".deploy-test-defaults"
            text, _ = tool("release", "prepare", OUTPUT / ("payengine-%s.tar.gz" % FIRST), home=home)
            self.assertIn("has no settings yet", text)
            script = home / "releases" / FIRST / "files/scripts/deploy-local.sh"
            run(script, "init", env={**os.environ, "DEPLOY_HOME": str(home)})
            created = (home / "settings.env").read_text()
            for line in ("DEMO_MAX_ACTIVE=5", "SIMULATION_MAX_RUNNING=2", "MAX_CONCURRENT_REQUESTS=64", "ALERT_DELIVERY=local",
                         "WEB_ADDRESS=127.0.0.1", "FRONT_PROXY=none"):
                self.assertIn("\n%s\n" % line, created)
        loud, other = Visitor().launch(), Visitor().launch()
        with ThreadPoolExecutor(41) as pool:
            flood = [pool.submit(loud.get, "/accounts") for _ in range(400)]
            source, destination = other.checking[:2]
            key = str(uuid.uuid4())
            # Both visitors have the same address here, so Nginx may refuse the payment for a moment as well.
            paid = pool.submit(wait_until, lambda: other.pay(source, destination, "1.23", key).status in (200, 201, 202), 30, "The payment")
            statuses = [one.result().status for one in flood]
            seconds = paid.result()
        self.assertLessEqual(set(statuses), {200, 429, 503})
        self.assertGreater(statuses.count(429) + statuses.count(503), 0)
        self.assertEqual(number("payment_db", "SELECT count(*) FROM payment_idempotency WHERE idempotency_key = '%s'" % key), 1)
        report("Of 400 requests at once, %d were answered and the others refused. Another visitor paid after %s s" % (
            statuses.count(200), seconds))

    def test_06_incompatible_migration(self):
        """Scenario K: after a migration that older programs do not understand, there is no way back"""
        before = {one for one in self.settled() if one[0] != "payments"}
        tool("release", "prepare", make_release(INCOMPATIBLE, schema=14, oldest=14))
        tool("release", "deploy", INCOMPATIBLE)
        self.assertEqual(payment_schema(), 14)
        text, _ = tool("release", "rollback", FIRST, expect=1)
        self.assertIn("works only with releases for version 14", text)
        self.assertEqual(running(), {INCOMPATIBLE})
        self.assert_known_payments_survive(before)
        report("The rollback was refused, and the newer release still works")

    def test_07_failure_without_a_way_back(self):
        """Scenario J: if no earlier release fits, the application stops and a person decides"""
        before = {one for one in self.settled() if one[0] != "payments"}
        tool("release", "prepare", make_release(BROKEN_MIGRATION, schema=15, oldest=15, unhealthy=True))
        text, _ = tool("release", "deploy", BROKEN_MIGRATION, expect=2)
        self.assertIn("cannot return automatically", text)
        self.assertEqual(running(), set())
        self.assertEqual(payment_schema(), 15)
        # The way out is a repaired version, and not an older database.
        tool("release", "prepare", make_release(REPAIRED, schema=15, oldest=15))
        tool("release", "deploy", REPAIRED)
        self.assertEqual(running(), {REPAIRED})
        self.assert_known_payments_survive(before)
        report("A repaired release works with every record of before")

    def test_08_backup_under_load_and_restoration(self):
        """Scenarios M and N: everything is restored into an independent deployment, which continues the work"""
        visitor = Visitor().launch()
        source, destination = visitor.checking[:2]
        paid, stop = [], threading.Event()

        def keep_paying():
            while not stop.is_set():
                key = str(uuid.uuid4())
                answer = visitor.pay(source, destination, "1.11", key)
                paid.append((key, answer.status, answer.json().get("id") if answer.status in (200, 201, 202) else None))
                # Within the quota of a visitor: 10 at once, and one more every two seconds.
                time.sleep(2)
        # A notification that exists only as an event in Kafka when the backup is taken.
        run("docker", "stop", containers()["notification-service"]["Id"])
        thread = threading.Thread(target=keep_paying)
        thread.start()
        try:
            time.sleep(4)
            text, seconds = tool("backup", "create", "under-load")
            report(text.strip())
            time.sleep(2)
        finally:
            stop.set()
            thread.join()
        self.assertEqual([one for one in paid if one[1] not in (200, 201, 202)], [], "The backup disturbed a visitor")
        name = re.search(r"\d{8}T\d{6}Z-under-load", text).group(0)
        place = HOME / "backups" / name
        self.assertEqual(oct(place.stat().st_mode)[-3:], "700")
        self.assertEqual({oct(one.stat().st_mode)[-3:] for one in place.iterdir()}, {"600"})
        text, _ = tool("backup", "test", name)
        report(text.strip())
        taken = json.loads((place / "backup.json").read_text())
        self.assertEqual(taken["release"]["version"], REPAIRED)
        original = {name: number("ledger_db", "SELECT count(*) FROM " + name) for name in ("journal_transactions", "ledger_entries")}

        # Two complete applications at the same time would need too much memory.
        run(ROOT / "scripts/deploy-local.sh", "stop", env={**os.environ, "DEPLOY_HOME": str(HOME)})
        self.assertIn("already has a database", tool("backup", "restore", place, expect=1)[0])
        self.assertIn("is not running", tool("backup", "create", expect=1)[0])
        self.restore_elsewhere(place, taken, paid, original)

    def restore_elsewhere(self, place, taken, paid, original):
        home = HOME.with_name(HOME.name + "-restored")
        shutil.rmtree(str(home), ignore_errors=True)
        home.mkdir(mode=0o700)
        text = (HOME / "settings.env").read_text()
        for old, new in ((setting("DEPLOY_PROJECT"), "payengine-restored-test"), ("18443", "28443"),
                         ("172.31.84.0/28", "172.31.85.0/28"), ("172.31.84.16/28", "172.31.85.16/28")):
            self.assertIn(old, text)
            text = text.replace(old, new)
        (home / "settings.env").write_text(text)
        tool("release", "prepare", OUTPUT / ("payengine-%s.tar.gz" % REPAIRED), home=home)
        files = home / "releases" / REPAIRED / "files"
        environment = {**os.environ, "DEPLOY_HOME": str(home)}
        refused = run(files / "scripts/backup.sh", "restore", place, check=False, env=environment)
        self.assertNotEqual(refused.returncode, 0)
        self.assertIn("is missing or empty", refused.stdout + refused.stderr)
        self.assertFalse((home / "restore-in-progress").exists())
        run(files / "scripts/deploy-local.sh", "init", env=environment)
        # The programs of this repository do not know the additional migrations of the test releases.
        self.assertIn("payment_db of the backup has version 15", tool("backup", "restore", place, home=home, expect=1)[0])

        # Killed in the middle, as if the computer had lost its power.
        command = [str(files / "scripts/backup.sh"), "restore", str(place)]
        process = subprocess.Popen(command, env=environment, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, universal_newlines=True)
        for line in process.stdout:
            if "is restored" in line:
                process.send_signal(signal.SIGKILL)
                break
        process.wait()
        process.stdout.close()
        refused = run(files / "scripts/deploy-local.sh", "start", check=False, env=environment)
        self.assertIn("was not restored completely", refused.stderr)
        report("An interrupted restoration cannot be started")
        started = time.time()
        done = run(*command, check=False, env=environment)
        self.assertEqual(done.returncode, 0, done.stdout + done.stderr)
        self.assertIn("was already restored", done.stdout)
        report(done.stdout.strip().splitlines()[-2])
        text, _ = tool("release", "deploy", REPAIRED, home=home)
        report("The restored deployment answered %d seconds after the restoration had begun" % (time.time() - started))

        # From here on, all helpers use the restored deployment.
        done = run(sys.executable, Path(__file__).resolve(), "Restored", check=False, env={
            **environment, "DEPLOY_HOME": str(home), "RESTORED_FROM": str(place), "ORIGINAL": json.dumps(original),
            "PAID": json.dumps(paid)})
        report(done.stdout.strip())
        self.assertEqual(done.returncode, 0, done.stderr[-4000:])


@unittest.skipUnless("RESTORED_FROM" in os.environ, "belongs to the restored deployment")
class Restored(unittest.TestCase):
    """Runs within the restored deployment, called by the last test above."""

    def test_records_and_recovery(self):
        taken = json.loads((Path(os.environ["RESTORED_FROM"]) / "backup.json").read_text())
        paid, original = json.loads(os.environ["PAID"]), json.loads(os.environ["ORIGINAL"])
        self.assertNotEqual(setting("DEPLOY_PROJECT"), taken["project"])
        # Unfinished work continues by itself, and the events of before reach the services again.
        wait_until(lambda: not unpublished(), 120, "Sending the events again")
        before = taken["databases"]
        check_finances()
        for database, table in (("account_db", "customers"), ("account_db", "accounts"), ("payment_db", "payments"),
                                ("payment_db", "refunds"), ("payment_db", "payment_idempotency"), ("fraud_db", "risk_assessments"),
                                ("ledger_db", "journal_transactions"), ("ledger_db", "ledger_entries")):
            self.assertGreaterEqual(number(database, "SELECT count(*) FROM " + table), before[database]["rows"][table], table)
        keys = {row[0]: row[1] for row in sql("payment_db", "SELECT idempotency_key, payment_id FROM payment_idempotency")}
        remembered = [one for one in paid if one[0] in keys]
        lost = [one for one in paid if one[0] not in keys]
        self.assertTrue(remembered)
        self.assertEqual([one for one in remembered if keys[one[0]] != one[2]], [])
        # The payments after the backup are the loss that a backup always has. None of them is lost in between.
        self.assertEqual(paid[:len(remembered)], remembered)
        states = dict(sql("payment_db", "SELECT id, status FROM payments"))
        # The fraud rules hold some of many payments in a short time.
        self.assertLessEqual({states[one[2]] for one in remembered}, {"COMPLETED", "FRAUD_REVIEW"})
        completed = [one[2] for one in remembered if states[one[2]] == "COMPLETED"]
        self.assertTrue(completed)
        report("%d payments from before the backup exist, of which %d are completed. %d from after it do not exist here" % (
            len(remembered), len(completed), len(lost)))

        # The notification service was stopped, and Kafka is new. Its events come from the databases again.
        wait_until(lambda: number("notification_db", "SELECT count(DISTINCT payment_id) FROM notifications WHERE payment_id IN ('%s')"
                                  % "','".join(completed)) == len(completed), 120, "Every notification")
        self.assertEqual(number("notification_db", """SELECT count(*) FROM (SELECT 1 FROM notifications
            GROUP BY payment_id, refund_id, account_id, notification_type, channel HAVING count(*) > 1) x"""), 0)
        report("Each of them has its notification, and none has the same one twice")
        workspaces = {name: {row[0] for row in sql(name, "SELECT DISTINCT workspace_id FROM " + table)}
                      for name, table in (("account_db", "accounts"), ("ledger_db", "ledger_entries"), ("payment_db", "payments"))}
        self.assertLessEqual(workspaces["payment_db"], workspaces["account_db"])
        self.assertLessEqual(workspaces["ledger_db"], workspaces["account_db"])

        self.assertEqual(request("GET", "/api/v1/accounts", headers={"Cookie": "__Host-payengine-session=" + "a" * 43}).status, 401)
        visitor = Visitor().launch()
        payment = visitor.pay(*visitor.checking[:2], "2.22").json()["id"]
        wait_until(lambda: visitor.status_of(payment) == "COMPLETED", 60, "A new payment")
        self.assertEqual(sum(visitor.balances().values()), Decimal("25000.00"))
        report("Sessions of before open nothing. A new visitor can pay")


if __name__ == "__main__":
    unittest.main(verbosity=2, failfast=True, argv=[sys.argv[0]] + (sys.argv[1:] or ["Releases"]))
