#!/usr/bin/env python3
"""Refuses a commit that has not passed: check_runs.py <commit> <workflow file>...

For each workflow, the newest finished run for exactly this commit, started in this repository and not by a stranger's
pull request, must have succeeded. Uses GITHUB_TOKEN if there is one; a public repository can be read without it.
"""
import json
import os
import re
import sys
import urllib.request

REPOSITORY = os.environ["GITHUB_REPOSITORY"]
TRUSTED = ("push", "workflow_dispatch", "schedule")


def runs(workflow, commit):
    address = "https://api.github.com/repos/%s/actions/workflows/%s/runs?head_sha=%s&per_page=50" % (REPOSITORY, workflow, commit)
    headers = {"Accept": "application/vnd.github+json"}
    if os.environ.get("GITHUB_TOKEN"):
        headers["Authorization"] = "Bearer " + os.environ["GITHUB_TOKEN"]
    with urllib.request.urlopen(urllib.request.Request(address, headers=headers), timeout=30) as answer:
        return json.loads(answer.read().decode())["workflow_runs"]


def main():
    commit, workflows = sys.argv[1], sys.argv[2:]
    if not re.match(r"^[0-9a-f]{40}$", commit) or not workflows:
        sys.exit("Which commit and which workflows?")
    problems = []
    for workflow in workflows:
        found = [one for one in runs(workflow, commit)
                 if one["event"] in TRUSTED and one["head_repository"]["full_name"] == REPOSITORY and one["head_sha"] == commit]
        newest = max(found, key=lambda one: one["run_number"]) if found else None
        result = (newest["conclusion"] or newest["status"]) if newest else "never ran"
        print("%-16s %s %s" % (workflow, result, newest["html_url"] if newest else ""))
        if result != "success":
            problems.append("%s: %s" % (workflow, result))
    if problems:
        sys.exit("Commit %s cannot be released. %s. A workflow can be started by hand for it" % (commit[:12], "; ".join(problems)))


main()
