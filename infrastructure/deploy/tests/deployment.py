"""What the checks of a containerized PayEngine share: its settings, its containers, and a visitor.

Run as a program, it prints the result of a query, which performance/finances.py uses: deployment.py <database> <query>
"""
import json
import os
import re
import ssl
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid
from decimal import Decimal
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
HOME = Path(os.environ.get("DEPLOY_HOME") or ROOT / ".deploy").resolve()
SCRIPT = ROOT / "scripts/deploy-local.sh"

PORTS = {"api-gateway": 8080, "account-service": 8081, "payment-service": 8082, "ledger-service": 8083,
         "fraud-service": 8084, "notification-service": 8085, "reconciliation-service": 8086}
DATABASES = ("account_db", "ledger_db", "payment_db", "fraud_db", "notification_db", "reconciliation_db")


def setting(name):
    for line in (HOME / "settings.env").read_text().splitlines():
        if line.startswith(name + "="):
            return line.split("=", 1)[1]
    raise SystemExit("%s is missing in the settings" % name)


def secret(name):
    return (HOME / "secrets" / name).read_text()


def run(*command, check=True, **options):
    done = subprocess.run([str(part) for part in command], stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                          universal_newlines=True, **options)
    if check and done.returncode:
        raise AssertionError("%s failed:\n%s%s" % (" ".join(map(str, command[:6])), done.stdout[-1500:], done.stderr[-1500:]))
    return done


def deploy(*arguments, **options):
    return run(SCRIPT, *arguments, env={**os.environ, "DEPLOY_HOME": str(HOME)}, **options)


def compose(*arguments, **options):
    return deploy("compose", *arguments, **options).stdout


def sql(database, query, user="postgres", **options):
    """Rows as lists of texts. Runs inside the container, because PostgreSQL has no port outside."""
    found = compose("exec", "-T", "postgres", "psql", "-U", user, "-d", database, "-v", "ON_ERROR_STOP=1", "-At",
                    "-F", "\t", "-c", query, **options)
    return [line.split("\t") for line in found.splitlines() if line]


def number(database, query):
    return int(sql(database, query)[0][0])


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


class Answer:
    def __init__(self, status, headers, body):
        self.status, self.headers, self.body = status, headers, body

    def json(self):
        return json.loads(self.body, parse_float=Decimal)

    @property
    def code(self):
        try:
            return self.json().get("code")
        except ValueError:
            return None


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *_):
        return None


def client():
    """Believes only the certificate of this deployment, so a wrong one is an error."""
    trust = ssl.create_default_context(cafile=str(HOME / "tls/certificate.pem"))
    trust.verify_flags |= 0x80000  # X509_V_FLAG_PARTIAL_CHAIN: the certificate is no authority, so it cannot sign others
    return urllib.request.build_opener(urllib.request.HTTPSHandler(context=trust), NoRedirect())


OPENER = None


def request(method, path, body=None, headers=None, timeout=35):
    """Through the published port, like a browser. Status 0 means that there was no answer."""
    global OPENER
    OPENER = OPENER or client()
    data = body if isinstance(body, bytes) else None if body is None else json.dumps(body).encode()
    message = urllib.request.Request(setting("PUBLIC_ORIGIN") + path, data, headers or {}, method=method)
    try:
        with OPENER.open(message, timeout=timeout) as response:
            return Answer(response.status, response.headers, response.read().decode())
    except urllib.error.HTTPError as error:
        return Answer(error.code, error.headers, error.read().decode())
    except OSError as error:
        return Answer(0, {}, str(error))


class Visitor:
    """An anonymous visitor with a cookie, a CSRF token and a workspace."""

    def __init__(self):
        self.cookie = self.csrf = self.generation = None

    def headers(self, more=None):
        headers = {"Accept": "application/json", "Origin": setting("PUBLIC_ORIGIN")}
        if self.cookie:
            headers["Cookie"] = self.cookie
        if self.csrf:
            headers.update({"X-CSRF-Token": self.csrf, "X-Workspace-Generation": str(self.generation)})
        headers.update(more or {})
        return headers

    def call(self, method, path, body=None, headers=None, **options):
        headers = self.headers(headers)
        if body is not None:
            headers["Content-Type"] = "application/json"
        return request(method, "/api/v1" + path, body, headers, **options)

    def get(self, path):
        """Waits if the quota is used up, as the page does."""
        for _ in range(20):
            answer = self.call("GET", path)
            if answer.status != 429:
                break
            time.sleep(int(answer.headers["Retry-After"]))
        return answer

    def read(self, path):
        answer = self.get(path)
        assert answer.status == 200, "%s: %s %s" % (path, answer.status, answer.body[:300])
        return answer.json()

    def remember(self, answer):
        session = answer.json()
        self.csrf, self.generation = session.get("csrfToken"), session.get("generation")
        return session

    def launch(self):
        started = time.time()
        answer = self.call("POST", "/demo/sessions", headers={"Idempotency-Key": str(uuid.uuid4())})
        assert answer.status < 300, "launch: %s %s" % (answer.status, answer.body[:300])
        self.cookie_header = answer.headers["Set-Cookie"]
        self.cookie = self.cookie_header.split(";")[0]
        self.wait_for_workspace(self.remember(answer))
        self.seconds = round(time.time() - started, 1)
        return self

    def wait_for_workspace(self, session):
        started = time.time()
        while session["status"] == "PREPARING" and time.time() - started < 120:
            time.sleep(0.5)
            session = self.remember(self.get("/demo/sessions/current"))
        assert session["status"] == "READY", session["status"]
        self.accounts = self.read("/accounts?size=50")["content"]
        self.checking = [one["id"] for one in self.accounts if one["accountType"] == "CHECKING"]

    def reset(self):
        self.wait_for_workspace(self.remember(self.call("POST", "/demo/sessions/current/reset")))

    def exit(self):
        return self.call("DELETE", "/demo/sessions/current").status

    def balances(self):
        found = self.read("/ledger/balances?" + "&".join("accountId=" + one["id"] for one in self.accounts))
        return {one["accountId"]: Decimal(one["balance"]) for one in found}

    def pay(self, source, destination, amount, key=None):
        body = {"sourceAccountId": source, "destinationAccountId": destination, "amount": str(amount), "currency": "USD",
                "description": "Deployment test"}
        return self.call("POST", "/payments", body, {"Idempotency-Key": key or str(uuid.uuid4())})

    def refund(self, payment, key=None):
        return self.call("POST", "/payments/%s/refund" % payment, {"reason": "Deployment test"},
                         {"Idempotency-Key": key or str(uuid.uuid4())})

    def status_of(self, payment):
        return self.read("/payments/" + payment)["status"]

    def workspace(self):
        """Visitors never learn it. The tests need it to look into the databases."""
        return sql("account_db", "SELECT workspace_id FROM accounts WHERE id = '%s'" % self.accounts[0]["id"])[0][0]


def transfers(payment):
    """The entries of the postings for a payment, from the ledger's own tables."""
    assert re.match(r"^[0-9a-f-]{36}$", payment)
    reference = sql("payment_db", "SELECT ledger_reference_id FROM payments WHERE id = '%s'" % payment)[0][0]
    return sql("ledger_db", """SELECT t.id, t.transaction_type, e.entry_type, e.amount FROM journal_transactions t
        JOIN ledger_entries e ON e.journal_transaction_id = t.id WHERE t.external_reference_id = '%s'""" % reference)


if __name__ == "__main__":
    for row in sql(*sys.argv[1:3]):
        print(" ".join(row))
