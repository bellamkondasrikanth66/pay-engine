#!/usr/bin/env python3
"""Checks a running deployment without changing anything: ./scripts/deploy-local.sh verify"""
import json
import sys

from deployment import PORTS, compose, containers, request, run, setting

results = []


def check(what, good, details=""):
    results.append(good)
    print("%s  %s%s" % ("ok     " if good else "PROBLEM", what, "" if good or not details else ": %s" % details))


def main():
    found = containers()
    jobs = {"postgres-init", "kafka-init"}
    for name, one in sorted(found.items()):
        state = one["State"]
        if name in jobs:
            check("%s has finished" % name, state["Status"] == "exited" and state["ExitCode"] == 0, state)
        else:
            health = state.get("Health", {}).get("Status")
            check("%s is healthy" % name, state["Running"] and health == "healthy", "%s, %s" % (state["Status"], health))
            check("%s was not ended for lack of memory" % name, not state["OOMKilled"])
            if one["RestartCount"]:
                print("note     %s was restarted %d times by Docker" % (name, one["RestartCount"]))
    expected = set(PORTS) | jobs | {"web", "postgres", "kafka", "redis"}
    check("all containers exist", set(found) == expected, set(found) ^ expected)

    published = {(name, port, binding["HostIp"], binding["HostPort"]) for name, one in found.items()
                 for port, bindings in (one["NetworkSettings"]["Ports"] or {}).items() for binding in bindings or []}
    check("only the web server has a port, on this computer only",
          published == {("web", "8443/tcp", setting("WEB_ADDRESS"), setting("WEB_PORT"))}, published)

    page = request("GET", "/")
    check("the page is delivered over HTTPS", page.status == 200 and '<div id="root">' in page.body, page.status)
    check("the page has its security headers", "script-src 'self'" in (page.headers.get("Content-Security-Policy") or "")
          and page.headers.get("X-Frame-Options") == "DENY")
    session = request("GET", "/api/v1/demo/sessions/current")
    check("the gateway answers, and Redis works", session.status == 200, session.body[:200])
    if session.status == 200:
        check("there is no development access", session.json().get("developmentAccess") is not True)
    answer = request("GET", "/api/v1/accounts")
    check("there is no data without a session", answer.status == 401, answer.status)
    for path in ("/actuator/health", "/actuator/prometheus", "/internal/v1/workspaces", "/swagger-ui/index.html",
                 "/v3/api-docs"):
        answer = request("GET", path)
        check("%s is not reachable" % path, answer.status == 404, answer.status)

    for name, port in PORTS.items():
        answer = json.loads(compose("exec", "-T", name, "wget", "-q", "-O", "-", "http://127.0.0.1:%d/actuator/health" % port,
                                    check=False) or "{}")
        check("%s reports that it is up" % name, answer.get("status") == "UP", answer)
    print("\n%d checks, %d problems" % (len(results), results.count(False)))
    sys.exit(0 if all(results) else 1)


main()
