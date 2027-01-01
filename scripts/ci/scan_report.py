#!/usr/bin/env python3
"""Shows the findings of Trivy or CodeQL in the summary of a workflow, and decides whether they stop it.

    scan_report.py <title> [--summary <file>] [--only-show] <report.json or report.sarif>...

- Trivy: a vulnerability or misconfiguration that is HIGH or CRITICAL stops the workflow if there is a fix for it.
  Everything else is only shown, because nobody could do anything about it here.
- CodeQL: a security finding with a severity of 7 or more stops it, and everything else is only shown.
- "--only-show" stops nothing, for images of others, which nobody can repair here. "--summary" writes the numbers for
  the manifest of a release.
"""
import datetime
import json
import os
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ORDER = ["CRITICAL", "HIGH", "MEDIUM", "LOW", "UNKNOWN"]


def accepted(file):
    """Without a complete explanation, an entry may not hide anything. Trivy reads its file itself."""
    entries, problems = [], []
    for block in re.split(r"\n\s*- id:", (ROOT / file).read_text(encoding="utf-8"))[1:]:
        name = block.split()[0]
        until = re.search(r"expired_at: (\d{4}-\d{2}-\d{2})", block)
        if not until or not re.search(r"statement: .{30,}", block) or not re.search(r"(purls|paths):", block):
            problems.append("%s in %s needs purls or paths, a statement and expired_at" % (name, file))
            continue
        days = (datetime.date.fromisoformat(until.group(1)) - datetime.date.today()).days
        if days > 190:
            problems.append("%s in %s is accepted for longer than half a year" % (name, file))
        count, paths = re.search(r"count: (\d+)", block), re.search(r"paths: \[(.*)\]", block)
        entries.append((name, paths.group(1) if paths else None, int(count.group(1)) if count and days >= 0 else 0))
    return entries, problems


def without_accepted(findings, entries):
    """Only if there are not more of them than were examined."""
    for rule, path, count in entries:
        same = {one for one in findings if one[1] == rule and one[2].rsplit(":", 1)[0] == path}
        if len(same) <= count:
            findings = findings - same
    return findings


def trivy(report):
    for result in report.get("Results") or []:
        for one in result.get("Vulnerabilities") or []:
            fixed = one.get("FixedVersion")
            yield (one["Severity"], one["VulnerabilityID"], "%s %s" % (one["PkgName"], one["InstalledVersion"]),
                   "fixed in %s" % fixed if fixed else "no fix yet", bool(fixed) and one["Severity"] in ORDER[:2])
        for one in result.get("Misconfigurations") or []:
            yield one["Severity"], one["ID"], result["Target"], one["Title"], one["Severity"] in ORDER[:2]


def codeql(report):
    for run in report["runs"]:
        tools = [run["tool"]["driver"]] + run["tool"].get("extensions", [])
        rules = {rule["id"]: rule for tool in tools for rule in tool.get("rules", [])}
        for one in run.get("results") or []:
            number = float(rules.get(one["ruleId"], {}).get("properties", {}).get("security-severity", 0))
            name = ("CRITICAL" if number >= 9 else "HIGH" if number >= 7 else "MEDIUM" if number >= 4 else
                    "LOW" if number else "UNKNOWN")
            place = one["locations"][0]["physicalLocation"]
            yield (name, one["ruleId"], "%s:%s" % (place["artifactLocation"]["uri"], place.get("region", {}).get("startLine", 1)),
                   one["message"]["text"].splitlines()[0][:200], number >= 7)


def main():
    title = sys.argv.pop(1)
    only_show = "--only-show" in sys.argv
    if only_show:
        sys.argv.remove("--only-show")
    summary = None
    if "--summary" in sys.argv:
        at = sys.argv.index("--summary")
        summary = Path(sys.argv[at + 1])
        del sys.argv[at:at + 2]
    found = set()
    for file in sys.argv[1:]:
        report = json.loads(Path(file).read_text(encoding="utf-8"))
        found.update(codeql(report) if "runs" in report else trivy(report))
    code = any(file.endswith(".sarif") for file in sys.argv[1:])
    file = ".codeql-accepted.yaml" if code else ".trivyignore.yaml"
    entries, problems = accepted(file)
    if code:
        found = without_accepted(found, entries)
    findings = sorted(found, key=lambda one: (ORDER.index(one[0]), one[1:]))
    counts = ", ".join("%d %s" % (sum(one[0] == name for one in findings), name.lower()) for name in ORDER if any(one[0] == name for one in findings))
    stopping = [] if only_show else [one for one in findings if one[4]]
    if summary:
        summary.write_text(json.dumps({
            "scanned": True, "scanner": "trivy", "date": datetime.date.today().isoformat(),
            "findings": {name: sum(one[0] == name for one in findings) for name in ORDER},
            "withRepair": sum(one[4] for one in findings), "accepted": [one[0] for one in entries]}) + "\n")
    lines = ["### %s" % title, "", "%s. %d of them have to be fixed. Accepted by %s: %s" % (
        counts or "No findings", len(stopping), file, ", ".join(one[0] for one in entries) or "nothing"), ""]
    if findings:
        lines += ["| Severity | Finding | Where | |", "|---|---|---|---|"]
        lines += ["| %s%s | %s | %s | %s |" % (one[0], " ❗" if one[4] else "", one[1], one[2], one[3].replace("|", "/")) for one in findings]
    lines += ["- " + problem for problem in problems]
    text = "\n".join(lines) + "\n"
    print(text)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
            summary.write(text)
    if os.environ.get("GITHUB_ACTIONS"):
        print("::notice title=%s::%s; %d to be fixed" % (title, counts or "No findings", len(stopping)))
        shown = ["%s %s, %s: %s" % one[:4] for one in stopping] + problems
        if shown:
            print("::error title=%s::%s" % (title, "%0A".join(shown[:40]).replace("\n", " ")))
        rest = ["%s %s, %s: %s" % one[:4] for one in findings if not one[4]]
        if rest:
            print("::warning title=%s, not stopping::%s" % (title, "%0A".join(rest[:40]).replace("\n", " ")))
    sys.exit(1 if stopping or problems else 0)


main()
