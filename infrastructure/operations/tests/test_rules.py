"""The rules of release.py and backup.py, without Docker: what they refuse, and that nothing changes then.

Everything happens in a temporary folder. Run with ./scripts/test-deployment.sh configuration
"""
import contextlib
import copy
import io
import json
import os
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
import unittest
from pathlib import Path
from unittest import mock

HERE = Path(__file__).resolve().parent
PLACE = tempfile.TemporaryDirectory()
os.environ["DEPLOY_HOME"] = PLACE.name + "/deployment"
sys.path.insert(0, str(HERE.parent))

import backup  # noqa: E402
import common  # noqa: E402
import release  # noqa: E402
from common import DATABASES, HOME, ROOT, Refused  # noqa: E402

REGISTRY = "registry.example/payengine"
COMMIT = "a" * 40
FILES = release.release_files()


def manifest(version="1.0.0", **changes):
    made = release.create_manifest(version, COMMIT, "2027-01-01T00:00:00Z", REGISTRY, ["linux/amd64", "linux/arm64"],
                                   {name: "sha256:%064x" % number for number, name in enumerate(release.IMAGES)},
                                   {"scanned": True}, ["feat: something"], dict(FILES))
    made.update(changes)
    return made


def reset(**settings):
    subprocess.run(["rm", "-rf", str(HOME)], check=True)
    HOME.mkdir(parents=True)
    values = {"DEPLOY_PROJECT": "payengine-rules-test", "RELEASE_REGISTRY": REGISTRY, "BACKUP_FOLDER": "backups",
              "BACKUP_KEEP": "2", "BACKUP_RESERVE_MB": "1"}
    values.update(settings)
    (HOME / "settings.env").write_text("".join("%s=%s\n" % pair for pair in values.items()))


def quiet(function, *arguments):
    """What a command printed. Nothing of it belongs into the output of the tests."""
    output = io.StringIO()
    with contextlib.redirect_stdout(output):
        function(*arguments)
    return output.getvalue()


class Manifests(unittest.TestCase):
    def refuses(self, made, reason):
        with self.assertRaisesRegex(Refused, reason):
            release.check_manifest(made, REGISTRY)

    def test_a_complete_one_is_accepted(self):
        for version in ("1.0.0", "1.0.1", "1.1.0", "0.2.0-test.1"):
            self.assertEqual(release.check_manifest(manifest(version), REGISTRY)["version"], version)

    def test_names_every_image_by_its_digest(self):
        lines = release.image_settings(manifest()).splitlines()[1:]
        self.assertEqual(len(lines), len(release.IMAGES))
        for line in lines:
            self.assertRegex(line, r"^IMAGE_[A-Z_]+=registry\.example/payengine/[a-z-]+@sha256:[0-9a-f]{64}$")
        overlay = (ROOT / "docker-compose.server.yml").read_text()
        self.assertEqual({line.split("=")[0] for line in lines}, set(re.findall(r"\$\{(IMAGE_[A-Z_]+):\?", overlay)))

    def test_refuses_versions_that_are_not_exact(self):
        for version in ("latest", "1.0", "v1.0.0", "1.0.0; rm -rf /", "../1.0.0", "01.0.0", "", None):
            self.refuses(dict(manifest(), version=version), "semantic version")

    def test_refuses_missing_foreign_and_mutable_images(self):
        made = manifest()
        for images, reason in (
                ({name: value for name, value in made["images"].items() if name != "web"}, "exactly the images"),
                (dict(made["images"], other="sha256:" + "1" * 64), "exactly the images"),
                (dict(made["images"], web="latest"), "no digest"),
                (dict(made["images"], web=None), "no digest"),
                (dict(made["images"], web=made["images"]["api-gateway"]), "same")):
            self.refuses(dict(made, images=images), reason)
        self.refuses(dict(made, registry="elsewhere.example/payengine"), "allows only")
        self.refuses(dict(made, registry="registry.example/payengine --privileged"), "not a valid address")

    def test_refuses_incomplete_descriptions(self):
        made = manifest()
        for name in ("commit", "created", "built", "platforms", "databases", "files", "security", "notes", "schema"):
            self.refuses({key: value for key, value in made.items() if key != name}, "not valid")
        databases = copy.deepcopy(made["databases"])
        databases["ledger_db"]["oldestCompatible"] = 99
        self.refuses(dict(made, databases=databases), "compatibility of ledger_db")
        del databases["ledger_db"]
        self.refuses(dict(made, databases=databases), "six databases")

    def test_refuses_files_outside_of_the_release(self):
        for name in ("../../settings.env", "/etc/passwd", "a/../../b", "a b"):
            self.refuses(dict(manifest(), files=dict(FILES, **{name: "0" * 64})), "unsafe name")


class Bundles(unittest.TestCase):
    def setUp(self):
        reset()
        self.bundle = Path(PLACE.name) / "payengine-1.0.0.tar.gz"
        release.write_bundle(manifest(), self.bundle)

    def rewrite(self, change):
        """The same bundle after somebody has changed it."""
        changed = self.bundle.with_name("changed.tar.gz")
        with tarfile.open(str(self.bundle)) as old, tarfile.open(str(changed), "w:gz") as new:
            for member in old.getmembers():
                change(new, member, old.extractfile(member).read())
        return changed

    def test_keeps_files_and_rights(self):
        made, contents = release.read_bundle(self.bundle)
        self.assertEqual(set(contents), set(FILES))
        self.assertEqual(contents["scripts/release.sh"][1], 0o755)
        self.assertEqual(contents["docker-compose.server.yml"], ((ROOT / "docker-compose.server.yml").read_bytes(), 0o644))
        private = [name for name in FILES if re.search(r"(^|/)(\.env|secrets|.*\.(pem|key|dump))$", name)]
        self.assertEqual(private, [])

    def test_the_same_release_gives_the_same_bundle(self):
        first = self.bundle.read_bytes()
        made, _ = release.read_bundle(self.bundle)
        release.write_bundle(made, self.bundle)
        self.assertEqual(self.bundle.read_bytes(), first)

    def test_refuses_changed_additional_and_missing_files(self):
        def add(archive, member, content):
            member.size = len(content)
            archive.addfile(member, io.BytesIO(content))

        def changed(archive, member, content):
            add(archive, member, content + (b"#" if member.name.endswith("deploy-local.sh") else b""))

        def missing(archive, member, content):
            if not member.name.endswith("deploy-local.sh"):
                add(archive, member, content)

        def additional(archive, member, content):
            add(archive, member, content)
            if member.name == "release.json":
                add(archive, tarfile.TarInfo("files/../../evil"), b"x")

        def link(archive, member, content):
            if member.name.endswith("deploy-local.sh"):
                member.type, member.linkname, content = tarfile.SYMTYPE, "/etc/passwd", b""
            add(archive, member, content)

        for change, reason in ((changed, "was changed"), (missing, "exactly the files"), (additional, "exactly the files"),
                               (link, "not a plain file")):
            with self.assertRaisesRegex(Refused, reason):
                release.read_bundle(self.rewrite(change))
        self.bundle.write_bytes(self.bundle.read_bytes()[:5000])
        with self.assertRaisesRegex(Refused, "cannot be read"):
            release.read_bundle(self.bundle)

    def prepare(self, bundle=None):
        with mock.patch.multiple(release, check_docker=mock.DEFAULT, check_images=mock.DEFAULT, compose=mock.DEFAULT,
                                 check_space=mock.DEFAULT):
            return quiet(release.prepare, [str(bundle or self.bundle)])

    def test_a_prepared_version_never_changes(self):
        self.prepare()
        self.prepare()
        other = Path(PLACE.name) / "other.tar.gz"
        release.write_bundle(dict(manifest(), commit="b" * 40), other)
        with self.assertRaisesRegex(Refused, "A version never changes"):
            self.prepare(other)
        self.assertEqual(release.installed("1.0.0")["commit"], COMMIT)

    def test_notices_changes_of_a_prepared_release(self):
        self.prepare()
        for name in ("files/scripts/deploy-local.sh", "images.env"):
            file = HOME / "releases/1.0.0" / name
            before = file.read_text()
            file.write_text(before + "#")
            with self.assertRaisesRegex(Refused, "was changed"):
                release.installed("1.0.0")
            file.write_text(before)
        with self.assertRaisesRegex(Refused, "not prepared. Known: 1.0.0"):
            release.installed("1.0.1")


class Compatibility(unittest.TestCase):
    """Which release may work with the databases as they are."""

    def setUp(self):
        reset()
        self.releases = {}

    def add(self, version, payment, oldest):
        made = manifest(version)
        made["databases"]["payment_db"] = {"version": payment, "oldestCompatible": oldest}
        self.releases[version] = made
        return made

    def compare(self, version, payment):
        actual = {name: one["version"] for name, one in self.releases[version]["databases"].items()}
        actual["payment_db"] = payment
        with mock.patch.multiple(release, known=lambda: list(self.releases), installed=self.releases.get):
            return release.compare_databases(self.releases[version], actual)

    def test_names_the_migrations(self):
        self.add("1.0.0", 12, 12)
        self.assertEqual(self.compare("1.0.0", 12), [])
        self.assertEqual(self.compare("1.0.0", 11), ["payment_db from 11 to 12"])

    def test_allows_the_return_only_if_the_newer_release_says_so(self):
        self.add("1.0.0", 12, 12)
        self.add("1.1.0", 13, 12)
        self.add("2.0.0", 14, 14)
        self.assertEqual(self.compare("1.0.0", 13), [])
        with self.assertRaisesRegex(Refused, "works only with releases for version 14"):
            self.compare("1.0.0", 14)
        with self.assertRaisesRegex(Refused, "no prepared release describes"):
            self.compare("1.0.0", 15)

    def test_the_file_describes_the_newest_migrations(self):
        """Who adds a migration must decide which older releases still work with it"""
        described = json.loads((ROOT / "infrastructure/release/database-compatibility.json").read_text())
        self.assertEqual(set(described), set(DATABASES))
        for name, one in described.items():
            folder = ROOT / "services" / one["service"] / "src/main/resources/db/migration"
            newest = max(int(re.match(r"V(\d+)__", file.name).group(1)) for file in folder.glob("V*.sql"))
            self.assertEqual(one["version"], newest, "%s: change version, and decide about oldestCompatible" % name)


class Backups(unittest.TestCase):
    def setUp(self):
        reset()

    def backup(self, name="20270101T000000Z", project="payengine-rules-test", **versions):
        place = HOME / "backups" / name
        place.mkdir(parents=True)
        for database in DATABASES:
            (place / (database + ".dump")).write_bytes(b"PGDMP" + database.encode())
        described = json.loads((ROOT / "infrastructure/release/database-compatibility.json").read_text())
        (place / "backup.json").write_text(json.dumps({
            "schema": 1, "taken": "2027-01-01T00:00:00Z", "project": project, "release": {"version": "1.0.0", "commit": COMMIT},
            "unfinishedWork": 0, "databases": {one: {"version": versions.get(one, described[one]["version"]), "rows": {},
                                                     "bytes": 10} for one in DATABASES}}))
        self.sign(place)
        return place

    @staticmethod
    def sign(place):
        (place / "SHA256SUMS").write_text("".join(
            "%s  %s\n" % (common.checksum(file), file.name) for file in sorted(place.iterdir()) if file.name != "SHA256SUMS"))

    def restore(self, place, volume=False, free=10**12):
        """Until the first command that would change something."""
        calls = []

        def run(*command, **_):
            calls.append(command)
            return subprocess.CompletedProcess(command, 0 if volume else 1, "", "")
        with mock.patch.multiple(backup, run=run, application_containers=dict, deploy=mock.DEFAULT,
                                 compose=mock.Mock(side_effect=AssertionError("would start now"))), \
                mock.patch("shutil.disk_usage", return_value=mock.Mock(free=free)):
            try:
                backup.restore([str(place)])
            finally:
                self.assertEqual([one for one in calls if one[1] != "volume" or one[2] != "inspect"], [])

    def refuses(self, place, reason, **options):
        with self.assertRaisesRegex(Refused, reason):
            self.restore(place, **options)
        self.assertFalse((HOME / "restore-in-progress").exists())

    def test_a_good_backup_would_be_restored(self):
        with self.assertRaisesRegex(AssertionError, "would start now"):
            self.restore(self.backup())
        self.assertTrue((HOME / "restore-in-progress").exists())

    def test_never_into_an_existing_database(self):
        self.refuses(self.backup(), "already has a database", volume=True)

    def test_refuses_missing_changed_and_incomplete_backups(self):
        place = self.backup()
        file = place / "ledger_db.dump"
        content = file.read_bytes()
        file.write_bytes(content[:-1] + b"?")
        self.refuses(place, "ledger_db.dump of the backup was changed or is damaged")
        file.unlink()
        self.refuses(place, "ledger_db.dump of the backup is missing")
        self.sign(place)
        self.refuses(place, "does not contain ledger_db.dump")
        file.write_bytes(content)
        (place / "SHA256SUMS").write_text("nonsense\n")
        self.refuses(place, "not valid")
        (place / "SHA256SUMS").unlink()
        self.refuses(place, "no checksums")
        self.refuses(HOME / "backups/20270102T000000Z", "There is no backup")

    def test_refuses_a_backup_of_a_newer_release(self):
        self.refuses(self.backup(payment_db=999), "payment_db of the backup has version 999")

    def test_refuses_without_space(self):
        self.refuses(self.backup(), "the restoration needs", free=0)

    def test_an_interrupted_restoration_belongs_to_one_backup(self):
        first, second = self.backup(), self.backup("20270102T000000Z", ledger_db=8)
        with self.assertRaisesRegex(AssertionError, "would start now"):
            self.restore(first)
        with self.assertRaisesRegex(Refused, "restoration of another backup"):
            self.restore(second, volume=True)
        with self.assertRaisesRegex(AssertionError, "would start now"):
            self.restore(first, volume=True)

    def test_deletes_only_old_backups_and_only_when_told(self):
        names = ["2027010%dT000000Z" % day for day in range(1, 6)]
        places = [self.backup(name) for name in names]
        other = self.backup("20260101T000000Z", project="another")
        (places[0] / "tested.json").write_text(json.dumps({"time": "2027-01-01T01:00:00Z"}))
        (places[1] / "notes.txt").write_text("mine")
        self.assertIn("Nothing was deleted", quiet(backup.prune, []))
        self.assertTrue(all(one.exists() for one in places))
        quiet(backup.prune, ["--yes"])
        # The newest two, the newest one that is known to work, one with a file of somebody, and another deployment.
        self.assertEqual([one.exists() for one in places], [True, True, False, True, True])
        self.assertTrue(other.exists())
        reset(BACKUP_KEEP="1")
        with self.assertRaisesRegex(Refused, "at least 2"):
            backup.prune([])


class Status(unittest.TestCase):
    """What Prometheus learns about backups."""

    def read(self):
        return dict(line.rsplit(" ", 1) for line in (HOME / "status/operations.prom").read_text().splitlines() if line[0] != "#")

    def test_says_nothing_about_backups_that_nobody_wants(self):
        reset(DISK_WARNING_PERCENT="20")
        backup.publish()
        self.assertEqual(self.read(), {'payengine_disk_free_limit_ratio{severity="warning"}': "0.2",
                                       'payengine_disk_free_limit_ratio{severity="critical"}': "0.05"})

    def test_reports_the_newest_backup_and_a_failure_until_the_next_success(self):
        reset()
        with mock.patch.object(backup, "save", side_effect=AssertionError("no space")):
            with self.assertRaisesRegex(AssertionError, "no space"):
                backup.create("")
        self.assertEqual(self.read()["payengine_backup_last_attempt_failed"], "1")
        self.assertEqual(self.read()["payengine_backup_last_success_timestamp_seconds"], "0")
        backup.publish()
        self.assertEqual(self.read()["payengine_backup_last_attempt_failed"], "1")
        with mock.patch.object(backup, "save", side_effect=lambda *_: Backups.backup(self)):
            backup.create("")
        self.assertEqual(self.read()["payengine_backup_last_attempt_failed"], "0")
        self.assertEqual(self.read()["payengine_backup_last_success_timestamp_seconds"], "1798761600")
        self.assertEqual(self.read()["payengine_backup_stored_bytes"], "60")
        self.assertEqual(oct((HOME / "status/operations.prom").stat().st_mode)[-3:], "644")

    sign = staticmethod(Backups.sign)


class Locks(unittest.TestCase):
    def test_only_one_at_a_time(self):
        reset()
        with common.lock("the first"):
            done = subprocess.run([sys.executable, str(HERE.parent / "release.py"), "deploy", "1.0.0"], stdout=subprocess.PIPE,
                                  stderr=subprocess.PIPE, universal_newlines=True)
            self.assertEqual(done.returncode, 1)
            self.assertIn("Another program is working on this deployment: the first", done.stderr)
        with common.lock("the next one"):
            pass


class Workflows(unittest.TestCase):
    """What GitHub may do by itself"""

    def workflow(self, name):
        text = (ROOT / ".github/workflows" / name).read_text(encoding="utf-8")
        return re.sub(r"(?m)^ *#.*$", "", text)

    def job(self, name, job):
        return re.search(r"(?ms)^  %s:\n(.*?)(?=^  \w[\w-]*:\n|\Z)" % job, self.workflow(name)).group(1)

    def test_only_a_person_starts_a_deployment(self):
        text = self.workflow("deploy.yml")
        started_by = re.search(r"(?ms)^on:\n(.*?)(?=^\S)", text).group(1)
        self.assertEqual(re.findall(r"(?m)^  (\w+):", started_by), ["workflow_dispatch"])
        deploy = self.job("deploy.yml", "deploy")
        self.assertIn("if: vars.DEPLOYMENT_ENABLED == 'true' && github.ref == 'refs/heads/main'", deploy)
        self.assertIn("environment: production", deploy)
        self.assertIn("needs: check", deploy)

    def test_publishing_is_switched_off(self):
        publish = self.job("release.yml", "publish")
        self.assertIn("if: github.event_name == 'push' && github.ref_type == 'tag' && vars.RELEASE_PUBLISHING == 'enabled'", publish)
        self.assertIn("environment: release", publish)
        for file in (ROOT / ".github/workflows").glob("*.yml"):
            text = self.workflow(file.name)
            if file.name == "release.yml":
                text = text.replace(publish, "")
            self.assertNotRegex(text, r"(packages|contents|attestations): write|ghcr\.io", file.name)
            self.assertNotRegex(text, r"pull_request_target|workflow_run|self-hosted|secrets\.|secrets: inherit", file.name)
            self.assertIn("\npermissions: {}\n", text, file.name)
            for action in re.findall(r"uses: (\S+)", text):
                self.assertRegex(action, r"@[0-9a-f]{40}$", file.name)

    def test_only_a_tag_of_main_is_a_release(self):
        folder = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, str(folder))

        def git(*command):
            return subprocess.run(["git", "-c", "user.name=Test", "-c", "user.email=test@example.com", "-c", "commit.gpgsign=false",
                                   "-c", "tag.gpgsign=false"] + list(command), cwd=str(folder), check=True,
                                  stdout=subprocess.PIPE, stderr=subprocess.PIPE, universal_newlines=True).stdout.strip()

        def release_commit(version):
            done = subprocess.run([str(ROOT / "scripts/ci/release_commit.sh"), version, "main"], cwd=str(folder),
                                  stdout=subprocess.PIPE, stderr=subprocess.PIPE, universal_newlines=True)
            return done.stdout.strip() if done.returncode == 0 else done.stderr.strip()
        git("init", "--quiet")
        git("checkout", "--quiet", "-b", "main")
        git("commit", "--quiet", "--allow-empty", "-m", "one")
        git("tag", "v1.2.0")
        git("tag", "-a", "v1.2.1-rc.1", "-m", "with a description")
        first = git("rev-parse", "HEAD")
        git("checkout", "--quiet", "-b", "other")
        git("commit", "--quiet", "--allow-empty", "-m", "never examined")
        git("tag", "v1.3.0")
        self.assertEqual(release_commit("1.2.0"), first)
        self.assertEqual(release_commit("1.2.1-rc.1"), first)
        self.assertIn("not part of main", release_commit("1.3.0"))
        self.assertIn("no tag", release_commit("1.2.9"))
        for version in ("", "latest", "v1.2.0", "1.2", "01.2.0", "1.2.0 ", "1.2.0;id", "$(id)", "main", "1.2.0\nx"):
            self.assertIn("not a version", release_commit(version), version)


if __name__ == "__main__":
    unittest.main(verbosity=1)
