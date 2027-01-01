#!/usr/bin/env python3
"""Checks the documentation: every link leads to an existing file and heading, every shell example can be read by
bash, and the README names every page. Addresses on the internet are not opened.
"""
import os
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
LINK = re.compile(r"\]\(([^)\s]+)\)")
BLOCK = re.compile(r"```.*?```", re.S)


def anchors(file, known={}):
    """The names that GitHub gives to the headings of a file."""
    if file not in known:
        names, seen = set(), {}
        for heading in re.findall(r"^#+ (.+)$", BLOCK.sub("", file.read_text(encoding="utf-8")), re.M):
            text = re.sub(r"\[([^\]]*)\]\([^)]*\)", r"\1", heading).replace("`", "").strip().lower()
            name = re.sub(r"[^\w\- ]", "", text).replace(" ", "-")
            number = seen.get(name, 0)
            seen[name] = number + 1
            names.add("%s-%d" % (name, number) if number else name)
        known[file] = names
    return known[file]


def check(file):
    text = file.read_text(encoding="utf-8")
    for link in LINK.findall(BLOCK.sub("", text)):
        if re.match(r"[a-z]+:", link):
            continue
        path, _, anchor = link.partition("#")
        target = Path(os.path.normpath(str(file.parent / path))) if path else file
        if not target.exists():
            yield "%s does not exist" % link
        elif anchor and target.suffix == ".md" and anchor not in anchors(target):
            yield "%s has no such heading" % link
    for example in re.findall(r"^ *```bash\n(.*?)```", text, re.S | re.M):
        done = subprocess.run(["bash", "-n"], input=example, universal_newlines=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        if done.returncode:
            yield "an example is no valid command: %s" % done.stderr.strip()[:200]


def main():
    readme = ROOT / "README.md"
    files = [readme] + sorted((ROOT / "docs").rglob("*.md"))
    problems = [(file, problem) for file in files for problem in check(file)]
    index = readme.read_text(encoding="utf-8")
    problems += [(file, "the README does not name this page") for file in files[1:] if file.relative_to(ROOT).as_posix() not in index]
    for file, problem in problems:
        print("%s: %s" % (file.relative_to(ROOT), problem))
    print("%d pages, %d problems" % (len(files), len(problems)))
    sys.exit(1 if problems else 0)


main()
