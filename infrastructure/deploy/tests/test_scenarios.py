"""Uses a deployment that was made for this test, and breaks its parts on purpose.

It only accepts a project whose name ends with "-test". ./scripts/test-deployment.sh creates one.
The numbers give the order, because the last tests need the records of the first ones.
"""
import json
import os
import sys
import threading
import time
import unittest
import uuid
from concurrent.futures import ThreadPoolExecutor
from decimal import Decimal

from deployment import (DATABASES, HOME, PORTS, ROOT, Visitor, compose, containers, deploy, number, request, run,
                        setting, sql, transfers, wait_until)

if not setting("DEPLOY_PROJECT").endswith("-test"):
    raise SystemExit("These tests stop and damage things. They only accept a project whose name ends with -test")

CUSTOMERS = {"Alex Morgan", "Daniel Carter", "Ethan Brooks", "Olivia Bennett", "Sarah Mitchell"}
TOTAL = Decimal("25000.00")
ANSWERED = (200, 201, 202)
RECORDS = {
    "account_db": ("customers", "accounts", "demo_workspaces"),
    "payment_db": ("payments", "refunds", "payment_idempotency", "payment_status_history"),
    "ledger_db": ("journal_transactions", "ledger_entries", "account_balances"),
    "fraud_db": ("risk_assessments",),
    "notification_db": ("notifications",),
}


def report(text):
    print("    " + text, flush=True)


def check_finances(*arguments):
    """The same check that the performance tests use, see performance/finances.py."""
    command = "%s %s" % (sys.executable, ROOT / "infrastructure/deploy/tests/deployment.py")
    done = run(sys.executable, ROOT / "performance/finances.py", *arguments, check=False,
               env={**os.environ, "DEPLOY_HOME": str(HOME), "FINANCES_SQL": command})
    lines = done.stdout.splitlines()
    assert done.returncode == 0, done.stdout + done.stderr
    report("Finances: %s. %s" % (lines[0], lines[-1]))


def is_healthy(name):
    return containers()[name]["State"].get("Health", {}).get("Status") == "healthy"


def own_processes(name):
    """Those of the container itself, and not the commands that these tests run in it at the same time."""
    one = containers()[name]
    lines = run("docker", "top", one["Id"], "-eo", "pid,ppid,uid,args").stdout.splitlines()[1:]
    family, size = {str(one["State"]["Pid"])}, 0
    while len(family) > size:
        size = len(family)
        family |= {line.split()[0] for line in lines if line.split()[1] in family}
    return [line for line in lines if line.split()[0] in family]


def start_again(*names):
    started = time.time()
    compose("up", "--detach", "--no-recreate", "--wait", *names)
    return round(time.time() - started, 1)


def fingerprint():
    """One value for the complete content of every important table."""
    return {"%s.%s" % (database, table): sql(database, "SELECT count(*), md5(string_agg(t::text, '|' ORDER BY t::text)) FROM %s t" % table)[0]
            for database, tables in RECORDS.items() for table in tables}


def rows():
    """One value for each record, to see whether one is missing or has changed. Without the workspaces that have ended,
    in which the worker notes its progress at any time."""
    return {(table, row[0]) for database, tables in RECORDS.items() for table in tables
            for row in sql(database, "SELECT md5(t::text) FROM %s t%s" % (
                table, " WHERE retired_at IS NULL" if table == "demo_workspaces" else ""))}


def unpublished():
    return sum(number(database, "SELECT count(*) FROM outbox_events WHERE status <> 'PUBLISHED'")
               for database in ("payment_db", "ledger_db"))


class Scenarios(unittest.TestCase):
    def setUp(self):
        self.visitors = []

    def tearDown(self):
        for visitor in self.visitors:
            visitor.exit()

    def visitor(self):
        visitor = Visitor().launch()
        self.visitors.append(visitor)
        return visitor

    def sources(self, visitor, minimum):
        """Accounts with enough money, those with the most first."""
        found = sorted(visitor.balances().items(), key=lambda one: -one[1])
        return [account for account, balance in found if balance >= minimum]

    def finished(self, visitor, answer, status="COMPLETED"):
        self.assertIn(answer.status, ANSWERED, answer.body)
        payment = answer.json()["id"]
        wait_until(lambda: visitor.status_of(payment) == status, 90, "The payment %s" % status)
        return payment

    def assert_one_transfer(self, payment, amount):
        entries = transfers(payment)
        self.assertEqual(sorted((kind, side, Decimal(value)) for _, kind, side, value in entries),
                         [("TRANSFER", "CREDIT", Decimal(amount)), ("TRANSFER", "DEBIT", Decimal(amount))])
        self.assertEqual(len({one[0] for one in entries}), 1)

    # ---------------------------------------------------------------------------------- scenario O
    def test_01_restrictions(self):
        """Only the page is reachable, containers have no rights, and nothing for development works"""
        report(deploy("verify").stdout.splitlines()[-1])
        for name in PORTS:
            user = compose("exec", "-T", name, "id", "-u").strip()
            self.assertEqual(user, "10001", name)
            written = compose("exec", "-T", name, "sh", "-c", "touch /app/x 2>/dev/null && echo yes || echo no").strip()
            self.assertEqual(written, "no", name)
        self.assertEqual(compose("exec", "-T", "web", "id", "-u").strip(), "101")
        self.assertIn("Read-only file system", run("docker", "exec", containers()["postgres"]["Id"], "touch", "/x", check=False).stderr)
        for name in ("postgres", "kafka", "redis"):
            processes = own_processes(name)
            self.assertTrue(processes)
            self.assertEqual([one for one in processes if one.split()[2] in ("0", "root")], [], name)
        secrets = [file.read_text() for file in (HOME / "secrets").iterdir()]
        for name, one in containers().items():
            self.assertEqual([1 for value in secrets if value in json.dumps(one)], [], "Docker shows a secret of %s" % name)

        # Names exist only for the networks that a container belongs to.
        def reaches(name, host, port):
            return not run("docker", "exec", containers()[name]["Id"], "nc", "-z", "-w", "2", host, str(port),
                           check=False).returncode
        self.assertTrue(reaches("web", "api-gateway", 8080))
        for name, host, port in (("web", "payment-service", 8082), ("web", "postgres", 5432), ("web", "redis", 6379),
                                 ("api-gateway", "postgres", 5432), ("api-gateway", "kafka", 19092),
                                 ("payment-service", "redis", 6379), ("account-service", "kafka", 19092),
                                 ("payment-service", "1.1.1.1", 443), ("postgres", "1.1.1.1", 443)):
            self.assertFalse(reaches(name, host, port), (name, host, port))

    def test_02_unsafe_starts(self):
        """Without its secrets, or with development access, a container does not start"""
        image = containers()["payment-service"]["Config"]["Image"]
        gateway = containers()["api-gateway"]["Config"]["Image"]
        secrets = ["--volume", "%s:/run/secrets:ro" % (HOME / "secrets")]
        private = ["--env", "SPRING_CONFIG_IMPORT=configtree:/run/secrets/"]
        attempts = {
            "payment-service without a folder for secrets": (image, private, "/run/secrets"),
            "api-gateway without secrets": (gateway, [], "service-secret must be a random value"),
            "api-gateway with development access": (gateway, secrets + private + [
                "--env", "LOCAL_DEVELOPMENT_ACCESS=true", "--env", "API_GATEWAY_ADDRESS=0.0.0.0"], "LOCAL_DEVELOPMENT_ACCESS"),
            "api-gateway with an insecure cookie": (gateway, secrets + private + [
                "--env", "SESSION_COOKIE_SECURE=false", "--env", "API_GATEWAY_ADDRESS=0.0.0.0"], "(?i)cookie"),
        }
        for what, (one, arguments, reason) in attempts.items():
            with self.subTest(what):
                done = run("docker", "run", "--rm", "--network", "none", "--memory", "448m", *arguments, one, check=False)
                self.assertNotEqual(done.returncode, 0, "It started")
                self.assertRegex(done.stdout + done.stderr, reason)

    def test_03_entrance(self):
        """Sessions, CSRF protection, quotas and addresses of pages work through the proxy"""
        visitor = self.visitor()
        for part in ("__Host-payengine-session=", "Secure", "HttpOnly", "SameSite=Strict", "Path=/"):
            self.assertIn(part.lower(), visitor.cookie_header.lower())
        source, destination = self.sources(visitor, 10)[:2]
        body = {"sourceAccountId": source, "destinationAccountId": destination, "amount": "1.00", "currency": "USD"}
        key = {"Idempotency-Key": str(uuid.uuid4())}
        before = visitor.balances()
        for what, headers in (("no token", {"X-CSRF-Token": ""}), ("a wrong token", {"X-CSRF-Token": "x" * 43}),
                              ("another website", {"Origin": "https://evil.example"})):
            answer = visitor.call("POST", "/payments", body, dict(key, **headers))
            self.assertEqual(answer.status, 403, (what, answer.body))
        self.assertEqual(visitor.balances(), before)
        answer = request("GET", "/api/v1/accounts", headers={"X-Development-Access": "true", "X-Workspace-Id": visitor.workspace()})
        self.assertEqual(answer.status, 401)
        # Each request claims another address, and still uses up the same quota.
        left = [int(request("GET", "/api/v1/demo/sessions/current", headers={
            "X-Forwarded-For": "203.0.113.%d" % one, "X-Real-IP": "203.0.113.%d" % one,
            "Forwarded": "for=203.0.113.%d" % one}).headers["X-RateLimit-Remaining"]) for one in range(10)]
        # One place becomes free each second. With a quota for each address, nothing would be used up.
        self.assertGreaterEqual(left[0] - left[-1], 5, left)
        for path in ("/payments", "/simulations/duplicate-payment", "/an/unknown/page"):
            answer = request("GET", path)
            self.assertEqual((answer.status, '<div id="root">' in answer.body), (200, True), path)
        for path in ("/assets/missing.js", "/.env", "/internal/v1/reviews"):
            self.assertEqual(request("GET", path).status, 404, path)
        for path in ("/reviews", "/fraud/rules", "/reconciliation/findings", "/../../internal/v1/reviews"):
            self.assertEqual(visitor.get(path).status, 404, path)
        self.assertEqual(request("POST", "/payments", {}).status, 403)

    # ------------------------------------------------------------------------------ scenarios B to H
    def test_04_demo(self):
        """Scenario B: a new visitor finds five customers and $25,000"""
        visitor = self.visitor()
        self.assertEqual({one["customerName"] for one in visitor.accounts}, CUSTOMERS)
        self.assertEqual(sum(visitor.balances().values()), TOTAL)
        for path in ("/payments/summary", "/payments?size=10", "/fraud/summary", "/notifications/summary",
                     "/reconciliation/summary", "/simulations"):
            self.assertEqual(visitor.get(path).status, 200, path)
        report("The workspace was ready after %s s, with %d accounts" % (visitor.seconds, len(visitor.accounts)))

    def test_05_payment(self):
        """Scenario C: one payment, one posting with two entries, two notifications, and a clean verification"""
        visitor = self.visitor()
        before = visitor.balances()
        source, destination = self.sources(visitor, 100)[:2]
        payment = self.finished(visitor, visitor.pay(source, destination, "37.25"))
        after = visitor.balances()
        self.assertEqual(before[source] - after[source], Decimal("37.25"))
        self.assertEqual(after[destination] - before[destination], Decimal("37.25"))
        self.assert_one_transfer(payment, "37.25")

        def notified():
            return sorted(row[0] for row in sql("notification_db", "SELECT notification_type FROM notifications WHERE payment_id = '%s'" % payment))
        wait_until(lambda: notified() == ["PAYMENT_COMPLETED", "PAYMENT_RECEIVED"], 60, "Both notifications")
        outcome = "SELECT COALESCE(outcome, '') FROM payment_snapshots WHERE payment_id = '%s'" % payment
        seconds = wait_until(lambda: (sql("reconciliation_db", outcome) or [[""]])[0][0] not in ("", "PENDING"), 240,
                             "The verification")
        self.assertEqual(sql("reconciliation_db", outcome), [["MATCHED"]])
        self.assertEqual(visitor.read("/reconciliation/summary")["confirmedDiscrepancies"], 0)
        report("The payment was verified after %s s: MATCHED" % seconds)

    def test_06_idempotency(self):
        """Scenario D: ten identical requests at the same time move the money once"""
        visitor = self.visitor()
        source, destination = self.sources(visitor, 100)[:2]
        before, key = visitor.balances(), str(uuid.uuid4())
        # The gateway accepts ten payment requests at once.
        with ThreadPoolExecutor(10) as pool:
            answers = list(pool.map(lambda _: visitor.pay(source, destination, "12.34", key), range(10)))
        self.assertEqual({one.status for one in answers} - set(ANSWERED), set(), [one.body for one in answers])
        self.assertEqual(len({one.json()["id"] for one in answers}), 1)
        payment = self.finished(visitor, answers[0])
        self.assert_one_transfer(payment, "12.34")
        self.assertEqual(before[source] - visitor.balances()[source], Decimal("12.34"))
        time.sleep(3)
        other = visitor.pay(source, destination, "12.35", key)
        self.assertEqual(other.status, 409, other.body)
        report("Answers: %s; the same key with another amount: 409" % sorted(one.status for one in answers))

    def test_07_fraud(self):
        """Scenario E: allowed, held and blocked payments, and only the allowed one is posted"""
        visitor = self.visitor()
        source, destination = self.sources(visitor, 100)[:2]
        allowed = self.finished(visitor, visitor.pay(source, destination, "20.00"))
        self.assert_one_transfer(allowed, "20.00")
        before = visitor.balances()
        held = visitor.pay(source, destination, "5000.00")
        self.assertEqual((held.status, held.json()["status"]), (202, "FRAUD_REVIEW"), held.body)
        blocked = visitor.pay(source, destination, "10000.00")
        self.assertEqual((blocked.status, blocked.code), (422, "PAYMENT_DECLINED"), blocked.body)
        for payment in (held.json()["id"], blocked.json()["payment"]["id"]):
            self.assertEqual(transfers(payment), [])
        self.assertEqual(visitor.balances(), before)
        decisions = {row[0] for row in sql("fraud_db", "SELECT decision FROM risk_assessments WHERE payment_id IN ('%s', '%s', '%s')"
                                           % (allowed, held.json()["id"], blocked.json()["payment"]["id"]))}
        self.assertEqual(decisions, {"ALLOW", "REVIEW", "BLOCK"})
        self.assertIn(visitor.call("POST", "/reviews/%s/approve" % held.json()["id"], {}).status, (403, 404))

    def test_08_refund(self):
        """Scenario F: two refunds of one payment create one reversal"""
        visitor = self.visitor()
        source, destination = self.sources(visitor, 100)[:2]
        before = visitor.balances()
        payment = self.finished(visitor, visitor.pay(source, destination, "55.50"))
        key = str(uuid.uuid4())
        first, repeated = visitor.refund(payment, key), visitor.refund(payment, key)
        self.assertIn(first.status, ANSWERED, first.body)
        self.assertEqual(first.json()["id"], repeated.json()["id"])
        wait_until(lambda: visitor.status_of(payment) == "REFUNDED", 60, "The refund")
        other = visitor.refund(payment)
        self.assertEqual(other.status, 409, other.body)
        original = transfers(payment)[0][0]
        self.assertEqual(number("ledger_db", "SELECT count(*) FROM journal_transactions WHERE reversal_of = '%s'" % original), 1)
        self.assertEqual(visitor.balances(), before)

    def simulate(self, visitor, scenario):
        for _ in range(60):
            answer = visitor.call("POST", "/simulations/%s/runs" % scenario, {}, {"Idempotency-Key": str(uuid.uuid4())})
            if answer.status not in (409, 429):
                break
            time.sleep(int(answer.headers.get("Retry-After") or 1))
        self.assertEqual(answer.status, 202, answer.body)
        path = "/simulation-runs/" + answer.json()["id"]
        wait_until(lambda: visitor.read(path)["completedAt"], 120, scenario)
        return visitor.read(path)

    def test_09_simulations(self):
        """Scenario G: all simulations pass, and the databases contain exactly what they claim"""
        visitor = self.visitor()
        scenarios = [one["id"] for one in visitor.read("/simulations")["simulations"]]
        self.assertEqual(len(scenarios), 10)
        for scenario in scenarios:
            run_ = self.simulate(visitor, scenario)
            self.assertEqual(run_["status"], "PASSED", (scenario, run_["problem"]))
            evidence = run_["evidence"]
            self.assertTrue(evidence["expectations"])
            source = (evidence.get("source") or {}).get("accountId")
            if source:
                stored = {tuple(row) for row in sql("payment_db", "SELECT id, status FROM payments WHERE source_account_id = '%s'" % source)}
                self.assertEqual(stored, {(one["id"], one["status"]) for one in evidence["payments"]}, scenario)
                posted = {row[0] for row in sql("ledger_db", """SELECT DISTINCT t.id FROM journal_transactions t
                    JOIN ledger_entries e ON e.journal_transaction_id = t.id JOIN ledger_accounts a ON a.id = e.ledger_account_id
                    WHERE a.external_account_id = '%s' AND t.transaction_type IN ('TRANSFER', 'REVERSAL')""" % source)}
                self.assertEqual(posted, {one["id"] for one in evidence["ledgerTransactions"]}, scenario)
            report("%-22s PASSED in %s ms" % (scenario, run_["durationMs"]))
        self.assertEqual(sum(visitor.balances().values()), TOTAL)

    def test_10_isolation(self):
        """Scenario H: two visitors see nothing of each other, and leaving ends the access"""
        with ThreadPoolExecutor(2) as pool:
            first, second = pool.map(lambda _: self.visitor(), range(2))
        self.assertEqual({one["id"] for one in first.accounts} & {one["id"] for one in second.accounts}, set())
        source, destination = self.sources(first, 100)[:2]
        before = second.balances()
        payment = self.finished(first, first.pay(source, destination, "9.99"))
        self.assertEqual(second.balances(), before)
        for path in ("/payments/" + payment, "/accounts/" + source, "/payments/%s/history" % payment):
            self.assertEqual(first.get(path).status, 200, path)
            self.assertEqual(second.get(path).status, 404, path)
        self.assertEqual(second.refund(payment).status, 404)
        own = self.sources(second, 100)[0]
        for answer in (second.pay(source, own, "1.00"), second.pay(own, destination, "1.00")):
            self.assertIn(answer.status, (404, 422), answer.body)
        self.assertEqual(second.balances(), before)
        old = first.accounts[0]["id"]
        first.reset()
        self.assertEqual(first.get("/accounts/" + old).status, 404)
        self.assertEqual(sum(first.balances().values()), TOTAL)
        self.assertEqual(first.exit(), 204)
        self.assertEqual(first.get("/accounts").status, 401)
        self.assertEqual(second.balances(), before)

    # ------------------------------------------------------------------------------ scenarios I to M
    def test_11_payment_service_is_killed(self):
        """Scenario I: the service ends while payments wait for the ledger, and each one still happens once"""
        visitor = self.visitor()
        accounts = self.sources(visitor, 50)
        orders = [(accounts[one % len(accounts)], accounts[(one + 1) % len(accounts)], "7.0%d" % one, str(uuid.uuid4()))
                  for one in range(4)]
        workspace = visitor.workspace()
        known = {row[0] for row in sql("payment_db", "SELECT id FROM payments WHERE workspace_id = '%s'" % workspace)}
        states = "SELECT id, status FROM payments WHERE workspace_id = '%s'" % workspace

        def new():
            return {row[0]: row[1] for row in sql("payment_db", states) if row[0] not in known}
        compose("pause", "ledger-service")
        try:
            with ThreadPoolExecutor(4) as pool:
                waiting = [pool.submit(visitor.pay, *order) for order in orders]
                wait_until(lambda: len(new()) == 4, 20, "Four payments in progress")
                time.sleep(1)
                during = new()
                run("docker", "kill", containers()["payment-service"]["Id"])
                answers = [one.result() for one in waiting]
        finally:
            compose("unpause", "ledger-service")
        self.assertFalse("COMPLETED" in during.values(), during)
        # Docker calls it unhealthy after a pause, and then refuses to start what depends on it.
        wait_until(lambda: is_healthy("ledger-service"), 60, "The health of the ledger after the pause")
        self.assertEqual({one.status for one in answers} & set(ANSWERED), set(), [one.body for one in answers])
        report("In progress: %s. The visitors got: %s" % (sorted(during.values()), sorted((one.status, one.code) for one in answers)))
        report("The service was ready again after %s s" % start_again("payment-service"))
        seconds = wait_until(lambda: set(new().values()) == {"COMPLETED"}, 180, "The recovery of all payments")
        repeated = [visitor.pay(*order) for order in orders]
        self.assertEqual({one.json()["id"] for one in repeated}, set(during), [one.body for one in repeated])
        for order, answer in zip(orders, repeated):
            self.assert_one_transfer(answer.json()["id"], order[2])
        self.assertEqual(sum(visitor.balances().values()), TOTAL)
        report("All four were completed after %s s without a visitor, and the repeated requests found them" % seconds)
        check_finances("--without-verification")

    def test_12_docker_restarts_a_crashed_service(self):
        """Scenario I: a process that ends by itself is started again by Docker"""
        before = containers()["payment-service"]["RestartCount"]
        compose("exec", "-T", "payment-service", "kill", "1", check=False)
        wait_until(lambda: containers()["payment-service"]["RestartCount"] > before, 60, "The restart")
        report("It was healthy again after %s s" % wait_until(lambda: is_healthy("payment-service"), 120, "The health"))

    def test_13_kafka_outage(self):
        """Scenario J: payments work without Kafka, and every event arrives once afterwards"""
        visitor = self.visitor()
        source, destination = self.sources(visitor, 100)[:2]
        wait_until(lambda: unpublished() == 0, 60, "An empty outbox")
        compose("stop", "kafka")
        payments = [self.finished(visitor, visitor.pay(source, destination, amount)) for amount in ("3.01", "3.02")]
        self.assertIn(visitor.refund(payments[0]).status, ANSWERED)
        wait_until(lambda: visitor.status_of(payments[0]) == "REFUNDED", 60, "The refund")
        ids = "', '".join(payments)
        stored = "SELECT notification_type, count(*) FROM notifications WHERE payment_id IN ('%s') GROUP BY 1" % ids
        waiting = unpublished()
        self.assertGreater(waiting, 0)
        self.assertEqual(sql("notification_db", stored), [])
        report("Without Kafka: 2 payments and 1 refund completed, %d events wait" % waiting)
        start_again("kafka")
        seconds = wait_until(lambda: unpublished() == 0, 180, "The delivery")
        expected = {"PAYMENT_COMPLETED": "2", "PAYMENT_RECEIVED": "2", "REFUND_ISSUED": "1", "REFUND_RECEIVED": "1"}
        wait_until(lambda: dict(sql("notification_db", stored)) == expected, 90, "The notifications")
        report("All events were delivered %s s after Kafka was ready, and each notification exists once" % seconds)
        check_finances("--without-verification")

    def test_14_redis_outage(self):
        """Scenario K: without sessions nobody gets in, and afterwards a visitor begins again"""
        visitor = self.visitor()
        source, destination = self.sources(visitor, 100)[:2]
        payments = number("payment_db", "SELECT count(*) FROM payments")
        compose("stop", "redis")
        refused = [visitor.get("/accounts"), visitor.pay(source, destination, "1.00"), request("GET", "/api/v1/demo/sessions/current")]
        self.assertEqual({one.status for one in refused}, {503}, [(one.status, one.body) for one in refused])
        self.assertEqual(request("GET", "/").status, 200)
        self.assertEqual(number("payment_db", "SELECT count(*) FROM payments"), payments)
        start_again("redis")
        wait_until(lambda: request("GET", "/api/v1/demo/sessions/current").status == 200, 60, "The gateway with Redis")
        self.assertEqual(visitor.get("/accounts").status, 401)
        self.visitors.remove(visitor)
        self.assertEqual(sum(self.visitor().balances().values()), TOTAL)
        report("Without Redis: %s. Afterwards the old session is unknown, and a new one works" % {one.code for one in refused})
        check_finances("--without-verification")

    def test_15_postgres_restart(self):
        """Scenario L: all records survive a restart of PostgreSQL, and the services connect again"""
        visitor = self.visitor()
        source, destination = self.sources(visitor, 100)[:2]
        self.finished(visitor, visitor.pay(source, destination, "4.01"))
        wait_until(lambda: unpublished() == 0, 60, "An empty outbox")
        time.sleep(3)
        before = rows()
        restarts = {name: one["RestartCount"] for name, one in containers().items()}
        compose("stop", "postgres")
        key = str(uuid.uuid4())
        answer = visitor.pay(source, destination, "4.02", key)
        self.assertIn(answer.status, (500, 502, 503, 504), answer.body)
        self.assertNotRegex(answer.body, "(?i)jdbc|hikari|exception|select ")
        start_again("postgres")
        # The payment may have waited for the database and happen now, which changes two balances.
        self.assertEqual({one for one in before - rows() if one[0] != "account_balances"}, set())
        seconds = wait_until(lambda: visitor.pay(source, destination, "4.02", key).status in ANSWERED, 90, "The payment")
        self.assert_one_transfer(self.finished(visitor, visitor.pay(source, destination, "4.02", key)), "4.02")
        report("During the outage: %s %s. The same request worked %s s after it, and the money moved once" % (
            answer.status, answer.code, seconds))
        self.assertEqual({name: one["RestartCount"] for name, one in containers().items()}, restarts)
        check_finances("--without-verification")

    def test_16_restart_of_everything(self):
        """Scenario M: stop ends everything cleanly, and after a start with new secrets each record is as before"""
        check_finances()
        before = fingerprint()
        migrations = {name: sql(name, "SELECT version, installed_on FROM flyway_schema_history ORDER BY 1") for name in DATABASES}
        started = time.time()
        deploy("stop")
        stopped = round(time.time() - started)
        codes = {name: one["State"]["ExitCode"] for name, one in containers().items()}
        # 143 is the answer of Java to a normal request to end, 137 would be a forced end.
        self.assertEqual(set(codes.values()) - {0, 143}, set(), codes)
        # The same moment is used to replace secrets, as docs/deployment/maintenance.md describes it.
        replaced = [HOME / "secrets" / name for name in ("LEDGER_SERVICE_SECRET", "API_GATEWAY_SERVICE_SECRET", "REDIS_PASSWORD",
                                                         "PAYMENT_DB_PASSWORD", "LEDGER_DB_OWNER_PASSWORD", "METRICS_TOKEN")]
        old = {file: file.read_text() for file in replaced}
        for file in replaced:
            file.unlink()
        deploy("init")
        self.assertEqual([file.name for file in replaced if file.read_text() == old[file]], [])
        started = time.time()
        deploy("start")
        report("Everything stopped within %d s and was ready again after %d s" % (stopped, time.time() - started))
        after = fingerprint()
        # The cleanup may only end workspaces, and only where their time is over.
        changed = {name for name in before if before[name] != after[name]}
        self.assertEqual(changed - {"account_db.demo_workspaces"}, set())
        self.assertEqual({name: sql(name, "SELECT version, installed_on FROM flyway_schema_history ORDER BY 1") for name in DATABASES}, migrations)
        deploy("smoke")
        check_finances()
        report("%d secrets were replaced, and everything works with the new ones" % len(replaced))


if __name__ == "__main__":
    unittest.main(verbosity=2, failfast="--failfast" in sys.argv)
