"""Scenario N: starts monitoring for a deployment, stops a service and waits for the alert.

    test_monitoring.py Monitoring        Prometheus, Alertmanager and Grafana, about six minutes
    test_monitoring.py FullMonitoring    also traces and logs, which needs over 4 GB for Docker

It only accepts a project whose name ends with "-test", and stops the monitoring at the end.
"""
import base64
import json
import sys
import time
import unittest
import urllib.error
import urllib.parse
import urllib.request

from deployment import HOME, PORTS, ROOT, Visitor, compose, deploy, run, setting, wait_until

if not setting("DEPLOY_PROJECT").endswith("-test"):
    raise SystemExit("This test stops a service. It only accepts a project whose name ends with -test")


def get(port, path, headers=None):
    message = urllib.request.Request("http://127.0.0.1:%s%s" % (setting(port), path), headers=headers or {})
    with urllib.request.urlopen(message, timeout=20) as response:
        return json.loads(response.read().decode())


def query(expression):
    return get("PROMETHEUS_PORT", "/api/v1/query?" + urllib.parse.urlencode({"query": expression}))["data"]["result"]


def value(expression):
    found = query(expression)
    return float(found[0]["value"][1]) if found else None


def grafana(path):
    login = "%s:%s" % (setting("GRAFANA_USER"), (HOME / "secrets/GRAFANA_PASSWORD").read_text())
    return get("GRAFANA_PORT", path, {"Authorization": "Basic " + base64.b64encode(login.encode()).decode()})


def alerts():
    return {(one["labels"]["alertname"], one["labels"].get("application") or one["labels"].get("service"))
            for one in get("ALERTMANAGER_PORT", "/api/v2/alerts?active=true")}


class Monitoring(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        deploy("start", "monitoring")
        cls.visitor = Visitor().launch()

    @classmethod
    def tearDownClass(cls):
        cls.visitor.exit()
        deploy("monitoring", "stop")

    def test_1_all_services_are_observed(self):
        """Prometheus reaches all seven services with the token, and nobody else does"""
        wait_until(lambda: value('count(up{job="payengine"} == 1)') == 7, 90, "Seven services that are up")
        targets = get("PROMETHEUS_PORT", "/api/v1/targets")["data"]["activeTargets"]
        addresses = {one["scrapeUrl"] for one in targets if one["labels"]["job"] == "payengine"}
        self.assertEqual(len(addresses), 7)
        self.assertEqual([one for one in addresses if "localhost" in one or "host.docker.internal" in one], [])
        answer = compose("exec", "-T", "web", "sh", "-c",
                         "wget -S -q -O /dev/null http://api-gateway:8080/actuator/prometheus 2>&1 || true")
        self.assertRegex(answer, "401|403|404")
        for name, port in PORTS.items():
            answer = compose("exec", "-T", name, "sh", "-c",
                             "wget -S -q -O /dev/null http://127.0.0.1:%d/actuator/prometheus 2>&1 || true" % port)
            self.assertRegex(answer, " 40[13]", name)

    def test_2_traffic_reaches_the_dashboards(self):
        """What visitors do appears in Prometheus and through Grafana"""
        finished = 'sum(payengine_payments_status_changes_total{status="COMPLETED"})'
        before = value(finished) or 0
        for payment in pay(self.visitor, 3):
            wait_until(lambda: self.visitor.status_of(payment) == "COMPLETED", 60, "The payment")
        wait_until(lambda: (value(finished) or 0) >= before + 3, 60, "The new payments in Prometheus")
        for what, expression in (("memory of Java", 'sum(jvm_memory_used_bytes{area="heap"})'),
                                 ("processor", "sum(process_cpu_usage)"),
                                 ("connections to PostgreSQL", "sum(hikaricp_connections_active + hikaricp_connections_idle)"),
                                 ("waiting events of Kafka", "sum(kafka_consumer_fetch_manager_records_lag)"),
                                 ("operations of Redis", "sum(payengine_redis_operations_seconds_count)")):
            with self.subTest(what):
                found = wait_until_value(expression)
                print("    %s: %s" % (what, found), flush=True)
        dashboards = grafana("/api/search?type=dash-db")
        self.assertEqual(len(dashboards), 6, dashboards)
        source = grafana("/api/datasources")
        prometheus = [one["uid"] for one in source if one["type"] == "prometheus"][0]
        through = grafana("/api/datasources/proxy/uid/%s/api/v1/query?query=%s" % (
            prometheus, urllib.parse.quote(finished)))
        self.assertGreaterEqual(float(through["data"]["result"][0]["value"][1]), before + 3)

    def test_3_an_alert_fires_and_resolves(self):
        """A stopped service is reported, and the report ends when it is back"""
        self.assertEqual({one for one in alerts() if one[0] == "ServiceDown"}, set())
        started = time.time()
        compose("stop", "notification-service")
        try:
            wait_until(lambda: any(one[0] == "ServiceDown" for one in alerts()), 300, "The alert")
            print("    The alert fired after %d s" % (time.time() - started), flush=True)
        finally:
            compose("up", "--detach", "--no-deps", "--no-recreate", "--wait", "notification-service")
        seconds = wait_until(lambda: not any(one[0] == "ServiceDown" for one in alerts()), 420, "The end of the alert")
        print("    It was resolved %s s after the service was healthy" % seconds, flush=True)

    def test_4_definitions_fit(self):
        """Every query of the dashboards and rules is valid for the metrics of the containers"""
        # The first reconciliation of a new workspace begins after two and a half minutes.
        wait_until(lambda: value("payengine_reconciliation_runs_seconds_count") is not None, 300, "A reconciliation")
        time.sleep(20)
        address = "http://localhost:" + setting("PROMETHEUS_PORT")
        done = run(sys.executable, ROOT / "infrastructure/observability/tests/check_definitions.py", address)
        print("    " + done.stdout.strip().splitlines()[-1], flush=True)


class FullMonitoring(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        deploy("start", "full")

    @classmethod
    def tearDownClass(cls):
        deploy("monitoring", "stop")
        deploy("start")

    def test_trace_and_logs_of_a_payment(self):
        """The trace of a payment reaches Tempo, and its log lines reach Loki"""
        visitor = Visitor().launch()
        pay(visitor, 20)
        visitor.exit()
        sources = {one["type"]: "/api/datasources/proxy/uid/%s" % one["uid"] for one in grafana("/api/datasources")}

        def services_of_trace():
            search = urllib.parse.urlencode({"q": '{resource.service.name="ledger-service"} && {resource.service.name="payment-service"}'})
            found = grafana(sources["tempo"] + "/api/search?" + search).get("traces") or []
            if not found:
                return set()
            text = json.dumps(grafana(sources["tempo"] + "/api/traces/" + found[0]["traceID"]))
            return {name for name in PORTS if name in text}
        wait_until(lambda: {"api-gateway", "payment-service", "ledger-service"} <= services_of_trace(), 120, "A trace")
        print("    One trace contains %s" % sorted(services_of_trace()), flush=True)

        def services_in_logs():
            search = urllib.parse.urlencode({"query": 'sum by (service) (count_over_time({service=~".+"}[15m]))'})
            found = grafana(sources["loki"] + "/loki/api/v1/query?" + search)["data"]["result"]
            return {one["metric"]["service"] for one in found}
        wait_until(lambda: services_in_logs() == set(PORTS), 120, "Logs of all services")


def pay(visitor, count):
    """Payments between different accounts, so that none is held because there are too many of one account."""
    accounts = [one[0] for one in sorted(visitor.balances().items(), key=lambda one: -one[1])][:5]
    answers = []
    for one in range(count):
        answer = visitor.pay(accounts[one % 5], accounts[(one + 1) % 5], "1.00")
        if answer.status == 429:
            time.sleep(int(answer.headers["Retry-After"]))
        else:
            answers.append(answer.json()["id"])
    return answers


def wait_until_value(expression):
    wait_until(lambda: value(expression) is not None, 60, expression)
    return value(expression)


if __name__ == "__main__":
    unittest.main(verbosity=2)
