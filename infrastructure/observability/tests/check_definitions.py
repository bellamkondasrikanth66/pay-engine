#!/usr/bin/env python3
"""Checks what Prometheus and Grafana would accept without a word, although nobody could use it.

Without an argument, only the files are read. With the address of a running Prometheus, every query is
executed as well, and metrics that no service delivers are listed. That needs a few minutes of requests,
because nothing can be calculated from none:

    check_definitions.py [http://localhost:9090]
"""
import json
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
FILES = ROOT / "infrastructure/observability"
# Never as a label or a group, because every value would be a time series of its own.
FORBIDDEN = re.compile(r"\b(customer|account|payment|workspace|session|transaction|trace|correlation)_?id\b"
                       r"|\b(reference|idempotency_key|email|client_ip|exception_message)\b", re.I)
WORDS = set("""sum rate increase max min avg count by without on ignoring group_left group_right or and unless offset
    bool histogram_quantile time vector absent clamp_min clamp_max le topk label_replace round
    max_over_time avg_over_time sum_over_time predict_linear scalar""".split())
# They appear with the first event of their kind. Until then, a panel says "No data".
ON_DEMAND = {"payengine_operator_actions_total", "payengine_simulations_refused_total",
             "payengine_demo_workspaces_ended_total", "payengine_gateway_rate_limited_total", "ALERTS", "payengine_demo_workspaces_refused_total",
             "process_resident_memory_bytes", "payengine_backup_last_success_timestamp_seconds",
             "payengine_backup_last_test_timestamp_seconds", "payengine_backup_last_attempt_failed",
             "payengine_backup_stored_bytes"}

problems = []


def metrics_of(expression):
    text = re.sub(r'\{[^}]*\}|"[^"]*"|\b(?:by|without|on|ignoring|group_left|group_right)\s*\([^)]*\)|\[[^\]]*\]', " ",
                  expression.replace("$__rate_interval", "1m"))
    return {name for name in re.findall(r"(?<![\w.])[a-zA-Z_:][\w:]*", text) if name not in WORDS}


def panels_of(panels):
    for panel in panels:
        yield from panels_of(panel.get("panels", []))
        if panel["type"] not in ("row", "text"):
            yield panel


def read_dashboards():
    expressions, identifiers = [], set()
    for file in sorted((FILES / "grafana/dashboards").glob("*.json")):
        board = json.loads(file.read_text())
        if board["uid"] in identifiers:
            problems.append("%s: another dashboard has the same uid" % file.name)
        identifiers.add(board["uid"])
        for panel in panels_of(board["panels"]):
            where = "%s, %s" % (file.name, panel["title"])
            if not panel["fieldConfig"]["defaults"].get("unit"):
                problems.append(where + ": no unit")
            if not panel["fieldConfig"]["defaults"].get("noValue"):
                problems.append(where + ": nothing explains an empty panel")
            for target in panel["targets"]:
                if target["datasource"]["uid"] not in ("prometheus", "loki", "tempo"):
                    problems.append(where + ": unknown data source")
                expressions.append((where, target["expr"]))
    if len(identifiers) != 6:
        problems.append("There are %d dashboards and not 6" % len(identifiers))
    return expressions


def read_rules():
    """The structure of these files is simple and already checked by promtool, so no YAML library is needed."""
    text = "\n".join((FILES / "prometheus/rules" / name).read_text() for name in ("alerts.yml", "recording.yml"))
    headings = {line[3:].strip().lower() for line in
                (ROOT / "docs/observability/troubleshooting.md").read_text().splitlines() if line.startswith("## ")}
    alerts = re.findall(r"- alert: (\w+)", text)
    runbooks = re.findall(r"runbook: (\S+)#(\w+)", text)
    if len(alerts) != len(runbooks):
        problems.append("An alert has no runbook")
    for document, heading in runbooks:
        if not (ROOT / document).exists() or heading not in headings:
            problems.append("The runbook %s#%s does not exist" % (document, heading))
    described = (ROOT / "docs/observability/alerting.md").read_text()
    for alert in set(alerts):
        if "`%s`" % alert not in described:
            problems.append("alerting.md does not mention " + alert)
    expressions = []
    for match in re.finditer(r"^( *)expr: (\|\n(?:\1 +.*\n?)+|.*)", text, re.M):
        # Comments are not part of the query.
        expressions.append(("a rule", re.sub(r"^\|\n", "", match.group(2))))
    # Both files for Alertmanager must group and repeat alerts in the same way.
    local, webhook = ((FILES / "alertmanager" / name).read_text().split("\nroute:", 1)[1]
                      for name in ("alertmanager.yml", "alertmanager-webhook.yml"))
    if not webhook.startswith(local.rstrip("\n")) or "url_file:" not in webhook[len(local.rstrip("\n")):]:
        problems.append("alertmanager-webhook.yml must be alertmanager.yml with one more receiver")
    return expressions, set(re.findall(r"- record: (\S+)", text))


def ask(address, path, **query):
    with urllib.request.urlopen(address + path + "?" + urllib.parse.urlencode(query), timeout=15) as answer:
        return json.load(answer)["data"]


def main():
    rules, recorded = read_rules()
    expressions = read_dashboards() + rules
    documented = (ROOT / "docs/observability/metrics.md").read_text()
    for where, expression in expressions:
        for label in FORBIDDEN.findall(re.sub(r'"[^"]*"', "", expression)):
            problems.append("%s: uses an ID as a label" % where)
        for metric in metrics_of(expression):
            if metric.startswith("payengine_"):
                base = re.sub(r"_(bucket|count|sum)$", "", metric)
                if base not in documented and "_events_dead_lettered_total" not in metric:
                    problems.append("%s: metrics.md does not describe %s" % (where, base))
            elif ":" in metric and metric not in recorded:
                problems.append("%s: no rule records %s" % (where, metric))
    if len(sys.argv) > 1:
        address = sys.argv[1].rstrip("/")
        delivered = set(ask(address, "/api/v1/label/__name__/values"))
        for where, expression in expressions:
            for variable, value in (("$__rate_interval", "2m"), ("${service}", ".+"), ("$service", ".+")):
                expression = expression.replace(variable, value)
            try:
                ask(address, "/api/v1/query", query=expression)
            except urllib.error.HTTPError as error:
                problems.append("%s: %s" % (where, error.read().decode()[:200]))
            for metric in sorted(metrics_of(expression) - delivered - ON_DEMAND):
                problems.append("%s: no service delivers %s" % (where, metric))
    for problem in sorted(set(problems)):
        print(problem)
    print("%d queries and rules checked, %d problems" % (len(expressions), len(set(problems))))
    sys.exit(1 if problems else 0)


main()
