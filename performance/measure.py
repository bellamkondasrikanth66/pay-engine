#!/usr/bin/env python3
"""Measures the isolated environment while a command runs: measure.py <folder> <command> [arguments]

Java processes are measured with "top", which counts compressed memory on a Mac, and "ps". Containers are
measured with "docker stats". Everything inside the services comes from their own metrics, so that it
does not depend on Prometheus. The sources do not overlap, except for the memory of the whole computer.
"""
import json
import re
import subprocess
import sys
import threading
import time
import urllib.request
from pathlib import Path

WORK = Path(__file__).resolve().parent / ".work"
PORTS = {"api-gateway": 18080, "account-service": 18081, "payment-service": 18082, "ledger-service": 18083,
         "fraud-service": 18084, "notification-service": 18085, "reconciliation-service": 18086}
INTERVAL = 5
SAMPLE = re.compile(r"^([a-zA-Z_:][\w:]*)(?:\{(.*)\})? ([^ ]+)")
LABEL = re.compile(r'(\w+)="([^"]*)"')


def run(*command):
    return subprocess.run(command, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, universal_newlines=True).stdout


def setting(name):
    for line in (WORK / "env").read_text().splitlines():
        if line.startswith(name + "="):
            return line.split("=", 1)[1]
    raise SystemExit("The environment is not running")


def scrape(service, token):
    """All samples as {name: [(labels, value)]}. A stopped service has none, which is not the same as zero."""
    request = urllib.request.Request("http://localhost:%d/actuator/prometheus" % PORTS[service],
                                     headers={"Authorization": "Bearer " + token})
    found = {}
    try:
        with urllib.request.urlopen(request, timeout=10) as response:
            for line in response.read().decode().splitlines():
                match = SAMPLE.match(line)
                if match:
                    found.setdefault(match.group(1), []).append(
                        (dict(LABEL.findall(match.group(2) or "")), float(match.group(3))))
    except OSError:
        pass
    return found


def total(samples, name, pick=sum, **labels):
    values = [value for given, value in samples.get(name, []) if all(given.get(k) == v for k, v in labels.items())]
    return pick(values) if values else None


def quantile(before, after, name, share, **labels):
    """The upper bound of the bucket, so the real value is at most this. None without enough samples."""
    buckets = {}
    for samples, sign in ((before, -1), (after, 1)):
        for given, value in samples.get(name + "_bucket", []):
            if all(given.get(k) == v for k, v in labels.items()):
                buckets[float(given["le"])] = buckets.get(float(given["le"]), 0) + sign * value
    if not buckets or buckets[max(buckets)] < 20:
        return None
    wanted = share * buckets[max(buckets)]
    return next(bound for bound in sorted(buckets) if buckets[bound] >= wanted)


def size(text):
    number, unit = re.match(r"([\d.]+)\s*([KMG]?)", text).groups()
    return float(number) * {"K": 1 / 1024, "": 1 / 1048576, "M": 1, "G": 1024}[unit]


def processes():
    pids = {(WORK / (service + ".pid")).read_text().strip(): service for service in PORTS
            if (WORK / (service + ".pid")).exists()}
    found = {service: {} for service in pids.values()}
    for line in run("top", "-l", "1", "-stats", "pid,mem,th").splitlines():
        # A star behind a PID only says that the process has started something else.
        parts = line.replace("*", " ").split()
        if len(parts) >= 3 and parts[0] in pids:
            found[pids[parts[0]]].update(memory=size(parts[1]), threads=int(parts[2].split("/")[0]))
    for line in run("ps", "-o", "pid=,time=", "-p", ",".join(pids) or "0").splitlines():
        pid, spent = line.split()
        seconds = 0.0
        for part in spent.split(":"):
            seconds = seconds * 60 + float(part)
        found[pids[pid]]["cpu"] = seconds
    return found


def containers():
    """Megabytes and the share of one processor core. Containers of other projects are left out."""
    found = {}
    for line in run("docker", "stats", "--no-stream", "--format", "{{.Name}} {{.MemUsage}} {{.CPUPerc}}").splitlines():
        name, memory, *_, cpu = line.split()
        if name.startswith("payengine-performance"):
            short = re.sub(r"^payengine-performance-(monitoring-)?|-1$", "", name)
            found[short] = {"memory": size(memory.replace("iB", "")), "cpu": float(cpu.rstrip("%")) / 100}
    return found


def swapped():
    return size(re.search(r"used = ([\d.]+M)", run("sysctl", "vm.swapusage")).group(1))


def sampled(token):
    one = {"time": time.time(), "processes": processes(), "containers": containers(), "swap": swapped()}
    for service in PORTS:
        metrics = scrape(service, token)
        if not metrics:
            one.setdefault("unreachable", []).append(service)
            continue
        one.setdefault("services", {})[service] = {
            "connections": total(metrics, "hikaricp_connections_active"),
            "waiting": total(metrics, "hikaricp_connections_pending"),
            "sessions": total(metrics, "payengine_database_sessions"),
            "lock_waits": total(metrics, "payengine_database_lock_waits"),
            "heap": (total(metrics, "jvm_memory_used_bytes", area="heap") or 0) / 1048576,
            "lag": total({"lag": [(labels, value) for labels, value in metrics.get(
                "kafka_consumer_fetch_manager_records_lag", []) if "." in labels.get("topic", "")]}, "lag"),
            "outbox": total(metrics, "payengine_outbox_pending"),
            "unfinished": total(metrics, "payengine_recovery_unresolved", state="AUTOMATIC"),
        }
    return one


def spread(values):
    values = [value for value in values if value is not None]
    return {"average": round(sum(values) / len(values), 1), "highest": round(max(values), 1),
            "first": round(values[0], 1), "last": round(values[-1], 1)} if values else None


def summarize(samples, before, after, seconds):
    first, last = samples[0]["processes"], samples[-1]["processes"]
    services = {}
    for service in PORTS:
        memory = spread([s["processes"].get(service, {}).get("memory") for s in samples])
        inside = [s.get("services", {}).get(service, {}) for s in samples]
        b, a = before[service], after[service]
        grown = lambda name: None if total(a, name) is None else round(total(a, name) - (total(b, name) or 0), 3)
        began, ended = first.get(service, {}).get("cpu"), last.get(service, {}).get("cpu")
        services[service] = {
            "process_memory_mb": memory,
            "cpu_cores": round((ended - began) / (samples[-1]["time"] - samples[0]["time"]), 2)
            if began is not None and ended is not None and ended >= began and len(samples) > 1 else None,
            "threads": spread([s["processes"].get(service, {}).get("threads") for s in samples]),
            "heap_mb": spread([i.get("heap") for i in inside]),
            "collections": grown("jvm_gc_pause_seconds_count"), "collection_seconds": grown("jvm_gc_pause_seconds_sum"),
            "connections_in_use": spread([i.get("connections") for i in inside]),
            "waiting_for_connection": spread([i.get("waiting") for i in inside]),
            "database_sessions": spread([i.get("sessions") for i in inside]),
            "lock_waits": spread([i.get("lock_waits") for i in inside]),
            "transactions": grown("payengine_database_committed"), "rollbacks": grown("payengine_database_rolled_back"),
            "deadlocks": grown("payengine_database_deadlocks"),
            "connection_timeouts": grown("hikaricp_connections_timeout_total"),
            "consumer_lag": spread([i.get("lag") for i in inside]), "outbox": spread([i.get("outbox") for i in inside]),
            "unfinished_payments": spread([i.get("unfinished") for i in inside]),
            "event_delay_p95_seconds_at_most": quantile(b, a, "payengine_events_delay_seconds", 0.95),
        }
        services[service] = {name: value for name, value in services[service].items() if value is not None}
    b, a = before["api-gateway"], after["api-gateway"]
    redis = {operation: {"operations": (total(a, "payengine_redis_operations_seconds_count", operation=operation) or 0)
                                       - (total(b, "payengine_redis_operations_seconds_count", operation=operation) or 0),
                         "p95_ms_at_most": (quantile(b, a, "payengine_redis_operations_seconds", 0.95, operation=operation) or 0) * 1000 or None,
                         "p99_ms_at_most": (quantile(b, a, "payengine_redis_operations_seconds", 0.99, operation=operation) or 0) * 1000 or None}
             for operation in sorted({labels["operation"] for labels, _ in a.get("payengine_redis_operations_seconds_count", [])})}
    ledger = {"p95_ms_at_most": (quantile(before["ledger-service"], after["ledger-service"], "payengine_ledger_postings_seconds", 0.95) or 0) * 1000 or None}
    names = sorted({name for s in samples for name in s["containers"]})
    boxes = {name: {"memory_mb": spread([s["containers"].get(name, {}).get("memory") for s in samples]),
                    "cpu_cores": round(sum(s["containers"].get(name, {}).get("cpu", 0) for s in samples) / len(samples), 2)}
             for name in names}
    return {"seconds": round(seconds), "samples": len(samples), "services": services, "containers": boxes,
            "totals": {"java_memory_mb": spread([sum(p.get("memory", 0) for p in s["processes"].values()) for s in samples]),
                       "container_memory_mb": spread([sum(c["memory"] for c in s["containers"].values()) for s in samples]),
                       "java_cpu_cores": round(sum(s.get("cpu_cores", 0) for s in services.values()), 2),
                       "database_sessions": spread([sum(i.get("sessions") or 0 for i in s.get("services", {}).values()) for s in samples]),
                       "swap_used_mb": spread([s["swap"] for s in samples])},
            "redis": redis, "ledger_posting": ledger}


def main():
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    folder, token = Path(sys.argv[1]), setting("METRICS_TOKEN")
    before = {service: scrape(service, token) for service in PORTS}
    samples, done = [sampled(token)], threading.Event()

    def collect():
        while not done.wait(INTERVAL):
            samples.append(sampled(token))

    collector = threading.Thread(target=collect)
    started = time.time()
    collector.start()
    code = subprocess.call(sys.argv[2:])
    seconds = time.time() - started
    done.set()
    collector.join()
    after = {service: scrape(service, token) for service in PORTS}
    result = summarize(samples, before, after, seconds)
    (folder / "resources.json").write_text(json.dumps(result, indent=2) + "\n")
    print(json.dumps(result["totals"]))
    sys.exit(code)


main()
