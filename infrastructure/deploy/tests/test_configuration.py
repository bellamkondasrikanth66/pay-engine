"""Tests the settings, the Compose files and what reaches an image. No container is started.

    python3 infrastructure/deploy/tests/test_configuration.py
"""
import json
import os
import re
import shutil
import subprocess
import tempfile
import unittest
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
SCRIPT = ROOT / "scripts/deploy-local.sh"
SERVICES = {"account-service", "payment-service", "ledger-service", "fraud-service", "notification-service",
            "reconciliation-service"}
OWN = {"api-gateway", "web"} | SERVICES
INFRASTRUCTURE = {"postgres", "postgres-init", "kafka", "kafka-init", "redis"}


class Deployment:
    """Settings of its own in a temporary folder."""

    def __init__(self):
        self.folder = tempfile.mkdtemp(prefix="payengine-configuration-")
        self.home = Path(self.folder) / "deployment"

    def run(self, *arguments, **variables):
        return subprocess.run([str(SCRIPT), *arguments], env={**os.environ, "DEPLOY_HOME": str(self.home), **variables},
                              stdout=subprocess.PIPE, stderr=subprocess.PIPE, universal_newlines=True)

    def config(self, *command, **variables):
        done = self.run(*command, "config", "--format", "json", **variables)
        assert done.returncode == 0, done.stderr
        return json.loads(done.stdout)

    def change(self, name, value):
        file = self.home / "settings.env"
        lines = [line for line in file.read_text().splitlines() if not line.startswith(name + "=")]
        file.write_text("\n".join(lines + ([] if value is None else ["%s=%s" % (name, value)])) + "\n")

    def write_secret(self, name, value):
        file = self.home / "secrets" / name
        file.chmod(0o600)
        file.write_text(value)

    def remove(self):
        shutil.rmtree(self.folder)


class ComposeFiles(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.deployment = Deployment()
        created = cls.deployment.run("init")
        assert created.returncode == 0, created.stderr
        cls.core = cls.deployment.config("compose")
        cls.monitoring = cls.deployment.config("monitoring")
        cls.services = cls.core["services"]
        cls.everything = dict(cls.services, **cls.monitoring["services"])

    @classmethod
    def tearDownClass(cls):
        cls.deployment.remove()

    def networks(self, name):
        return set(self.everything[name]["networks"])

    def secrets(self, name):
        return {one["source"] for one in self.services[name].get("secrets", [])}

    def test_contains_every_part(self):
        self.assertEqual(set(self.services), OWN | INFRASTRUCTURE)
        self.assertEqual(set(self.monitoring["services"]),
                         {"prometheus", "alertmanager", "alert-receiver", "grafana", "tempo", "loki", "alloy"})

    def test_only_the_web_server_publishes_a_port(self):
        published = {name: one["ports"] for name, one in self.services.items() if one.get("ports")}
        self.assertEqual(set(published), {"web"})
        for name, one in self.everything.items():
            for port in one.get("ports", []):
                self.assertEqual(port["host_ip"], "127.0.0.1", name)

    def test_every_network_but_one_is_private(self):
        open_networks = {name for name, one in self.core["networks"].items() if not one.get("internal")}
        self.assertEqual(open_networks, {"public"})
        self.assertEqual({name for name in self.services if "public" in self.networks(name)}, {"web"})

    def test_each_container_reaches_only_what_it_needs(self):
        self.assertEqual(self.networks("web"), {"public", "edge"})
        self.assertEqual(self.networks("api-gateway"), {"edge", "services", "sessions"})
        self.assertEqual(self.networks("redis"), {"sessions"})
        self.assertEqual(self.networks("postgres"), {"data"})
        self.assertEqual(self.networks("kafka"), {"events"})
        self.assertEqual(self.networks("account-service"), {"services", "data"})
        for name in SERVICES - {"account-service"}:
            self.assertEqual(self.networks(name), {"services", "data", "events"}, name)
        self.assertEqual({name for name in self.everything if "edge" in self.networks(name)}, {"web", "api-gateway"})

    def test_no_container_has_more_rights_than_it_needs(self):
        for name, one in self.services.items():
            with self.subTest(name):
                self.assertEqual(one["cap_drop"], ["ALL"])
                self.assertEqual(one["security_opt"], ["no-new-privileges:true"])
                self.assertTrue(one.get("mem_limit"))
                self.assertTrue(one.get("pids_limit"))
                self.assertFalse(one.get("cap_add"))
                if name not in ("kafka", "kafka-init"):
                    self.assertTrue(one.get("read_only"))
        for name, one in self.everything.items():
            self.assertFalse(one.get("privileged"), name)
            self.assertNotIn(one.get("network_mode"), ("host",), name)
            for volume in one.get("volumes", []):
                self.assertNotIn("docker.sock", volume.get("source", ""), name)
                if volume["type"] == "bind":
                    self.assertTrue(volume.get("read_only"), (name, volume))

    def test_a_service_has_only_its_own_secrets(self):
        for name in SERVICES:
            area = name.split("-")[0].upper()
            databases = {one for one in self.secrets(name) if "_DB_" in one}
            self.assertTrue(databases)
            self.assertEqual({one for one in databases if not one.startswith(area + "_DB_")}, set(), name)
            self.assertNotIn("POSTGRES_ADMIN_PASSWORD", self.secrets(name))
            self.assertNotIn("REDIS_PASSWORD", self.secrets(name))
        self.assertEqual(self.secrets("web"), {"tls-certificate", "tls-key"})
        self.assertEqual(self.secrets("kafka"), set())

    def test_no_secret_is_a_variable_or_a_build_argument(self):
        values = [file.read_text() for file in (self.deployment.home / "secrets").iterdir()]
        text = json.dumps([self.core, self.monitoring])
        self.assertEqual([value for value in values if value in text], [])
        for name, one in self.everything.items():
            variables = dict(one.get("environment") or {}, **((one.get("build") or {}).get("args") or {}))
            for variable, value in variables.items():
                if re.search("PASSWORD|SECRET|TOKEN", variable) and not variable.endswith("FILE"):
                    self.assertIsNone(value, (name, variable))

    def test_nothing_for_development_is_switched_on(self):
        for name in SERVICES | {"api-gateway"}:
            environment = self.services[name]["environment"]
            for variable in ("LOCAL_DEVELOPMENT_ACCESS", "OPERATOR_MODE_ENABLED", "SPRINGDOC_API_DOCS_ENABLED",
                             "SPRINGDOC_SWAGGER_UI_ENABLED"):
                self.assertEqual(environment[variable], "false", (name, variable))
        gateway = self.services["api-gateway"]["environment"]
        self.assertEqual(gateway["SESSION_COOKIE_SECURE"], "true")
        self.assertEqual(gateway["GATEWAY_ALLOWED_ORIGINS"], "https://localhost:8443")
        self.assertEqual(gateway["GATEWAY_TRUSTED_PROXIES"],
                         self.core["networks"]["edge"]["ipam"]["config"][0]["subnet"])

    def test_containers_find_each_other_by_name(self):
        for name in SERVICES | {"api-gateway"}:
            for variable, value in self.services[name]["environment"].items():
                if variable == "GATEWAY_ALLOWED_ORIGINS":
                    continue  # The address in the browser of a visitor.
                self.assertNotRegex(str(value), r"localhost|127\.0\.0\.1", (name, variable))
                address = re.match(r"^http://([a-z-]+):", str(value))
                if address:
                    self.assertIn(address.group(1), self.everything, (name, variable))

    def test_shares_nothing_with_development(self):
        development = set(re.findall(r"^name: (\S+)", (ROOT / "docker-compose.yml").read_text(), re.M)) or {"payengine"}
        self.assertNotIn(self.core["name"], development)
        for kind in ("volumes", "networks"):
            for one in self.core[kind].values():
                self.assertTrue(one["name"].startswith(self.core["name"] + "_"), one)
                self.assertFalse(one.get("external"), one)

    def test_variables_of_the_shell_change_nothing(self):
        other = self.deployment.config("compose", WEB_ADDRESS="0.0.0.0", LOCAL_DEVELOPMENT_ACCESS="true",
                                       DEPLOY_PROJECT="payengine", PUBLIC_ORIGIN="http://evil.example",
                                       SERVICE_JAVA_OPTIONS="-Xmx1m", COMPOSE_FILE="docker-compose.yml")
        self.assertEqual(other, self.core)

    def test_everything_from_others_has_an_exact_version(self):
        for name, one in self.everything.items():
            if not one["image"].startswith("payengine/"):
                self.assertRegex(one["image"], r":v?\d+\.\d+\S*@sha256:[0-9a-f]{64}$", name)
        for file in (ROOT / "infrastructure/docker").glob("*.Dockerfile"):
            for image in re.findall(r"^FROM (?:--\S+ )?(\S+)", file.read_text(), re.M):
                if ":" in image:
                    self.assertRegex(image, r"@sha256:[0-9a-f]{64}$", file.name)

    def test_the_broker_gets_the_same_corrected_libraries_as_the_services(self):
        pom, broker = ((ROOT / name).read_text() for name in ("pom.xml", "infrastructure/docker/kafka.Dockerfile"))
        for name in ("lz4-java", "snappy-java"):
            version = re.search(r"<%s\.version>(.+?)<" % name, pom).group(1)
            self.assertIn("/%s/%s/%s-%s.jar /opt/kafka/libs/" % (name, version, name, version), broker)


class Settings(unittest.TestCase):
    def setUp(self):
        self.deployment = Deployment()
        self.addCleanup(self.deployment.remove)
        self.created = self.deployment.run("init")
        self.assertEqual(self.created.returncode, 0, self.created.stderr)

    def refused(self, *messages, deployment=None):
        deployment = deployment or self.deployment
        done = deployment.run("check")
        self.assertNotEqual(done.returncode, 0, "These settings were accepted")
        for message in messages:
            self.assertIn(message, done.stderr)
        for file in (deployment.home / "secrets").iterdir():
            value = file.read_text()
            self.assertFalse(len(value) > 20 and value in done.stderr + done.stdout, "A secret was printed")

    def content(self):
        return {str(file): file.read_text() for file in self.deployment.home.rglob("*") if file.is_file()}

    def test_new_settings_are_valid_and_private(self):
        done = self.deployment.run("check")
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual(self.deployment.home.stat().st_mode & 0o777, 0o700)
        secrets = [file.read_text() for file in (self.deployment.home / "secrets").iterdir()]
        self.assertEqual(len(set(secrets)), len(secrets))
        self.assertTrue(all(re.match("^[0-9a-f]{48}$", one) for one in secrets))
        printed = self.created.stdout + self.created.stderr
        self.assertEqual([one for one in secrets if one in printed], [])

    def test_a_second_init_keeps_everything(self):
        before = self.content()
        done = self.deployment.run("init")
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual(self.content(), before)

    def test_init_adds_only_what_is_missing(self):
        before = self.content()
        missing = self.deployment.home / "secrets/REDIS_PASSWORD"
        missing.unlink()
        self.assertEqual(self.deployment.run("init").returncode, 0)
        after = self.content()
        self.assertNotEqual(after.pop(str(missing)), before.pop(str(missing)))
        self.assertEqual(after, before)

    def test_refuses_secrets_that_protect_nothing(self):
        secrets = self.deployment.home / "secrets"
        (secrets / "PAYMENT_SERVICE_SECRET").unlink()
        self.deployment.write_secret("REDIS_PASSWORD", "")
        self.deployment.write_secret("METRICS_TOKEN", "change-me")
        self.deployment.write_secret("ACCOUNT_SERVICE_SECRET", "a" * 48)
        self.deployment.write_secret("LEDGER_DB_PASSWORD", (secrets / "FRAUD_DB_PASSWORD").read_text())
        self.refused("The secret PAYMENT_SERVICE_SECRET is missing or empty", "REDIS_PASSWORD is missing or empty",
                     "METRICS_TOKEN is not a random value", "ACCOUNT_SERVICE_SECRET is not a random value",
                     "LEDGER_DB_PASSWORD has the same value as another one")

    def test_refuses_settings_that_open_something(self):
        def try_out(case):
            name, value, message = case
            other = Deployment()
            try:
                shutil.copytree(str(self.deployment.home), str(other.home))
                other.change(name, value)
                self.refused(message, deployment=other)
            except AssertionError as problem:
                return "%s: %s" % (name, problem)
            finally:
                other.remove()
        cases = (
            ("WEB_ADDRESS", "0.0.0.0", "WEB_ADDRESS must be 127.0.0.1"),
            ("PUBLIC_ORIGIN", "http://localhost:8443", "PUBLIC_ORIGIN must be one address with https://"),
            ("EDGE_SUBNET", "0.0.0.0/0", "EDGE_SUBNET must be a small private network"),
            ("LOCAL_DEVELOPMENT_ACCESS", "true", "LOCAL_DEVELOPMENT_ACCESS is not a setting of this deployment"),
            ("DEPLOY_PROJECT", "payengine", "DEPLOY_PROJECT must not be the name of another environment"),
            ("FRONT_PROXY", "everybody", "FRONT_PROXY must be none or host"),
            ("PUBLIC_SUBNET", "0.0.0.0/0", "PUBLIC_SUBNET must be a private network"),
            ("ALERT_DELIVERY", "webhook", "alert-webhook-url must contain one address with https://"),
            ("DISK_WARNING_PERCENT", "much", "DISK_WARNING_PERCENT must be a whole number"),
            ("SERVICE_MEMORY", None, "SERVICE_MEMORY is missing or empty"))
        # Each case has settings of its own, so they do not have to wait for each other.
        with ThreadPoolExecutor(3) as pool:
            self.assertEqual([one for one in pool.map(try_out, cases) if one], [])

    def test_refuses_an_open_folder_and_a_wrong_certificate(self):
        self.deployment.home.chmod(0o755)
        self.refused("Other users can open")
        self.deployment.home.chmod(0o700)
        self.deployment.change("PUBLIC_ORIGIN", "https://payengine.example")
        self.refused("The certificate is not for payengine.example")

    def test_starting_checks_the_settings_first(self):
        (self.deployment.home / "secrets/PAYMENT_DB_PASSWORD").unlink()
        done = self.deployment.run("start")
        self.assertNotEqual(done.returncode, 0)
        self.assertIn("Nothing was started", done.stderr)


class PrivateFiles(unittest.TestCase):
    def test_git_ignores_everything_that_init_creates(self):
        for path in (".deploy/settings.env", ".deploy/secrets/REDIS_PASSWORD", ".deploy/tls/key.pem",
                     ".deploy-test/secrets/REDIS_PASSWORD", ".env", ".env.deploy"):
            done = subprocess.run(["git", "check-ignore", "-q", path], cwd=str(ROOT))
            self.assertEqual(done.returncode, 0, path)

    def test_the_example_contains_no_secret(self):
        for line in (ROOT / ".env.deploy.example").read_text().splitlines():
            self.assertNotRegex(line, r"^\s*\w*(PASSWORD|SECRET|TOKEN)\w*=")

    def test_private_files_never_reach_a_build(self):
        """Builds an image from a folder with such files, and looks at what Docker has received."""
        private = (".env", ".env.deploy", ".deploy/secrets/REDIS_PASSWORD", ".deploy/tls/key.pem", ".git/config",
                   ".claude/settings.json", ".vscode/settings.json", "backup.dump", "logs/payment.log", "key.pem",
                   "services/.env", "services/payment-service/.env.local", "services/payment-service/target/app.jar",
                   "services/payment-service/src/main/resources/server.p12", "frontend/.env.production",
                   "frontend/node_modules/x/index.js", "frontend/test-results/trace.zip", "libs/x/server.key",
                   "infrastructure/observability/compose.yml", "performance/.work/environment.env", "data/16/base",
                   "infrastructure/nginx/server.pem", "CLAUDE.md", "docs/overview.md")
        wanted = ("pom.xml", "services/payment-service/src/main/java/App.java", "frontend/src/main.tsx",
                  "infrastructure/nginx/nginx.conf")
        with tempfile.TemporaryDirectory(prefix="payengine-context-") as folder:
            context, received = Path(folder) / "context", Path(folder) / "received"
            for name in private + wanted:
                file = context / name
                file.parent.mkdir(parents=True, exist_ok=True)
                file.write_text("x")
            shutil.copy(str(ROOT / ".dockerignore"), str(context))
            (Path(folder) / "Dockerfile").write_text("FROM scratch\nCOPY . /\n")
            done = subprocess.run(["docker", "build", "--quiet", "--file", str(Path(folder) / "Dockerfile"), "--output",
                                   "type=local,dest=%s" % received, str(context)], stdout=subprocess.PIPE,
                                  stderr=subprocess.PIPE, universal_newlines=True)
            self.assertEqual(done.returncode, 0, done.stderr)
            found = {str(file.relative_to(received)) for file in received.rglob("*") if file.is_file()}
        self.assertEqual(found, set(wanted))


if __name__ == "__main__":
    unittest.main(verbosity=2)
