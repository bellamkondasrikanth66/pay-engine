#!/usr/bin/env python3
"""Counts the tests in JUnit reports, for the summary of a workflow.

    test_report.py <title> <pattern of the files>...

It writes a table into the summary, and a message for the counts and for every failed test. Only names, counts and
a few lines of an error are shown. The reports themselves also contain the output and all settings of a test, so
they are never uploaded. Without a single test, or with a failed one, the exit code is 1.
"""
import glob
import os
import re
import sys
import xml.etree.ElementTree as ElementTree

SECRET = re.compile(r"(?i)((?:password|secret|token|cookie|authorization)[^\s=:]*\s*[=:]\s*)\S+|\b[0-9a-f]{40,}\b")

COLOUR = re.compile(r"\x1b\[[0-9;]*m")


def clean(message, text):
    """The reason in a few words, and what Playwright says about it, without anything that looks like a secret."""
    lines = (message or text or "").strip().splitlines()[:1]
    lines += re.findall(r"^\s*(?:Expected|Received|>)[^\n]*", COLOUR.sub("", text or ""), re.M)[:5]
    return SECRET.sub(lambda found: (found.group(1) or "") + "***", " | ".join(line.strip() for line in lines))[:500]


def escape(text):
    return text.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")


def group_of(file):
    """The Maven module, or nothing for a project that is one module."""
    return file.split("/target/")[0] if "/target/" in file else ""


def read(files):
    groups, failures = {}, []
    for file in files:
        for suite in ElementTree.parse(file).getroot().iter("testsuite"):
            counts = groups.setdefault(group_of(file), {"tests": 0, "failures": 0, "errors": 0, "skipped": 0, "time": 0.0})
            for case in suite.findall("testcase"):
                counts["tests"] += 1
                counts["time"] += float((case.get("time") or "0").replace(",", ""))
                for kind, name in (("failure", "failures"), ("error", "errors"), ("skipped", "skipped")):
                    found = case.find(kind)
                    if found is None:
                        continue
                    counts[name] += 1
                    if kind != "skipped":
                        failures.append(("%s.%s" % (case.get("classname", ""), case.get("name", "")),
                                         clean(found.get("message"), found.text)))
    return groups, failures


def main():
    title, files = sys.argv[1], sorted({file for pattern in sys.argv[2:] for file in glob.glob(pattern, recursive=True)})
    groups, failures = read(files)
    total = {name: sum(one[name] for one in groups.values()) for name in ("tests", "failures", "errors", "skipped", "time")}
    passed = total["tests"] - total["failures"] - total["errors"] - total["skipped"]
    rows = ["### %s" % title, "", "| | Tests | Passed | Failed | Errors | Skipped | Time |",
            "|---|---:|---:|---:|---:|---:|---:|"]
    for name, one in sorted(groups.items()) + [("**Together**", total)]:
        rows.append("| %s | %d | %d | %d | %d | %d | %.0f s |" % (
            name, one["tests"], one["tests"] - one["failures"] - one["errors"] - one["skipped"], one["failures"],
            one["errors"], one["skipped"], one["time"]))
    rows += [""] + ["- `%s`: %s" % failure for failure in failures]
    text = "\n".join(rows) + "\n"
    print(text)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
            summary.write(text)
    if os.environ.get("GITHUB_ACTIONS"):
        print("::notice title=%s::%d tests: %d passed, %d failed, %d errors, %d skipped" % (
            title, total["tests"], passed, total["failures"], total["errors"], total["skipped"]))
        for name, message in failures[:8]:
            print("::error title=%s::%s" % (escape(name)[:200], escape(message)))
    sys.exit(0 if total["tests"] and not failures else 1)


main()
