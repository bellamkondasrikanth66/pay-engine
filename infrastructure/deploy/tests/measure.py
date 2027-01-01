#!/usr/bin/env python3
"""Measures what the containers need: while they start, without visitors, and with one, five and ten of them.

    DEPLOY_HOME=... measure.py <file for the result> [seconds for each step]

It restarts the whole deployment, so it only accepts a project whose name ends with "-test". Memory is what
"docker stats" shows: the memory of a container without the files that Linux merely keeps because there is room.
It does not contain what was moved to the swap file, which is therefore in the result as well.
"""
import json
import re
import subprocess
import sys
import threading
import time

from deployment import PORTS, Visitor, compose, containers, deploy, number, run, setting, sql

PROJECT = setting("DEPLOY_PROJECT")
if not PROJECT.endswith("-test"):
    raise SystemExit("This restarts everything. It only accepts a project whose name ends with -test")
UNITS = {"B": 1 / 1048576, "KiB": 1 / 1024, "MiB": 1, "GiB": 1024}
LINE = re.compile(r"%s-(?P<part>(?:monitoring-)?[a-z-]+)-\d+ (?P<memory>[\d.]+)(?P<unit>[KMG]?i?B) / \S+ (?P<cpu>[\d.]+)%%" % PROJECT)


class Recorder:
    """Keeps every value that Docker reports, about one each second for each container."""

    def __init__(self):
        self.samples = []
        self.process = subprocess.Popen(["docker", "stats", "--format", "{{.Name}} {{.MemUsage}} {{.CPUPerc}}"],
                                        stdout=subprocess.PIPE, universal_newlines=True)
        threading.Thread(target=self.read, daemon=True).start()

    def read(self):
        for line in self.process.stdout:
            found = LINE.search(line)
            if found:
                self.samples.append((time.time(), found["part"], float(found["memory"]) * UNITS[found["unit"]],
                                     float(found["cpu"])))

    def step(self, what, started):
        """Average and highest values of each container, and of all together."""
        parts, latest, sums = {}, {}, {}
        for moment, part, memory, cpu in list(self.samples):
            if moment >= started:
                parts.setdefault(part, []).append((memory, cpu))
                # Docker reports the containers one after the other, so the last value of each one counts.
                latest[part] = (moment, memory, cpu)
                known = [one for one in latest.values() if moment - one[0] < 4]
                if moment - started > 2:
                    sums[int(moment)] = (sum(one[1] for one in known), sum(one[2] for one in known))
        sums = list(sums.values())
        result = {"seconds": round(time.time() - started), "containers": {
            part: {"memory_mib": round(sum(m for m, _ in values) / len(values), 1),
                   "memory_peak_mib": round(max(m for m, _ in values), 1),
                   "cpu_percent": round(sum(c for _, c in values) / len(values), 1),
                   "cpu_peak_percent": round(max(c for _, c in values), 1)} for part, values in sorted(parts.items())},
            "sum": {"memory_mib": round(sum(m for m, _ in sums) / len(sums)), "memory_peak_mib": round(max(m for m, _ in sums)),
                    "cpu_percent": round(sum(c for _, c in sums) / len(sums)), "cpu_peak_percent": round(max(c for _, c in sums))}}
        print("%-12s %5d MiB (highest %d), processor %d %% (highest %d %%)" % (
            what, result["sum"]["memory_mib"], result["sum"]["memory_peak_mib"], result["sum"]["cpu_percent"],
            result["sum"]["cpu_peak_percent"]), flush=True)
        return result


def java():
    """Heap after use, and connections, from the protected metrics of each service."""
    found = {}
    for name, port in PORTS.items():
        text = compose("exec", "-T", name, "sh", "-c", 'wget -q -O - --header "Authorization: Bearer $(cat '
                       '/run/secrets/METRICS_TOKEN)" http://127.0.0.1:%d/actuator/prometheus' % port)

        def total(metric, labels=""):
            return sum(float(value) for value in re.findall(r"(?m)^%s\{[^}]*%s[^}]*\} (\S+)" % (metric, labels), text))
        found[name] = {"heap_mib": round(total("jvm_memory_used_bytes", 'area="heap"') / 1048576),
                       "heap_committed_mib": round(total("jvm_memory_committed_bytes", 'area="heap"') / 1048576),
                       "other_java_memory_mib": round(total("jvm_memory_used_bytes", 'area="nonheap"') / 1048576),
                       "collections_seconds": round(total("jvm_gc_pause_seconds_sum"), 2),
                       "connections": round(total("hikaricp_connections"))}
    return found


def swapped():
    """Memory of each container that is not in the other values, because it is on the disk."""
    return {name: int(run("docker", "exec", one["Id"], "cat", "/sys/fs/cgroup/memory.swap.current").stdout) // 1048576
            for name, one in containers().items() if one["State"]["Running"]}


def behave(visitor, until):
    """Looks at the overview every five seconds, and pays every fifteen."""
    accounts = sorted(visitor.balances().items(), key=lambda one: -one[1])
    turn = 0
    while time.time() < until:
        for path in ("/demo/sessions/current", "/payments?size=10", "/payments/summary", "/fraud/summary", "/notifications/summary"):
            visitor.get(path)
        visitor.balances()
        if turn % 3 == 0:
            visitor.pay(accounts[turn // 3 % 4][0], accounts[(turn // 3 + 1) % 4][0], "1.00")
        turn += 1
        time.sleep(5)


def main():
    length = int(sys.argv[2]) if len(sys.argv) > 2 else 60
    recorder, result = Recorder(), {}
    deploy("stop")
    started = time.time()
    deploy("start")
    result["start_seconds"] = round(time.time() - started)
    result["start"] = recorder.step("start", started)
    time.sleep(20)
    started = time.time()
    time.sleep(length)
    result["idle"] = recorder.step("idle", started)
    visitors = []
    try:
        for count in (1, 5, 10):
            while len(visitors) < count:
                visitors.append(Visitor().launch())
            started = time.time()
            threads = [threading.Thread(target=behave, args=(one, started + length)) for one in visitors]
            for one in threads:
                one.start()
            for one in threads:
                one.join()
            result["visitors_%d" % count] = recorder.step("%d visitors" % count, started)
            result["visitors_%d" % count]["database_connections"] = number(
                "postgres", "SELECT count(*) FROM pg_stat_activity WHERE backend_type = 'client backend' AND datname LIKE '%_db'")
        result["java_after_10_visitors"] = java()
        result["swapped_mib"] = swapped()
        print("Swapped: %d MiB" % sum(result["swapped_mib"].values()), flush=True)
    finally:
        for one in visitors:
            one.exit()
        recorder.process.terminate()
    result["restarts"] = {name: one["RestartCount"] for name, one in containers().items()}
    result["database_mib"] = {row[0]: int(row[1]) for row in sql(
        "postgres", "SELECT datname, pg_database_size(datname) / 1048576 FROM pg_database WHERE datname LIKE '%_db' ORDER BY 1")}
    result["disk_mib"] = {name: int(compose("exec", "-T", name, "du", "-sk", folder).split()[0]) // 1024
                          for name, folder in (("postgres", "/var/lib/postgresql"), ("kafka", "/var/lib/kafka/data"))}
    result["computer"] = json.loads(run("docker", "info", "--format", '{"memory_mib": "{{.MemTotal}}", "processors": "{{.NCPU}}", '
                                        '"architecture": "{{.Architecture}}", "system": "{{.OperatingSystem}}"}').stdout)
    result["computer"]["memory_mib"] = int(result["computer"]["memory_mib"]) // 1048576
    with open(sys.argv[1], "w") as file:
        json.dump(result, file, indent=2)
        file.write("\n")


main()
