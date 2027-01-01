#!/usr/bin/env python3
"""Checks the built page in a folder: check_page.py frontend/dist

Every file that the page names exists, and nothing of a development computer is in it.
"""
import gzip
import re
import sys
from pathlib import Path

FORBIDDEN = {
    "the address of a local server": r"https?://(localhost|127\.0\.0\.1):\d+",
    "a source map": r"//# sourceMappingURL=",
    "the client of the development server": r"/@vite/client|__vite_hmr",
    "something that looks like a private key": r"-----BEGIN [A-Z ]*PRIVATE KEY",
}


def main():
    folder = Path(sys.argv[1])
    page = (folder / "index.html").read_text()
    problems = []
    for name in re.findall(r'(?:src|href)="(/[^"]+)"', page):
        if not (folder / name.lstrip("/")).is_file():
            problems.append("The page needs %s, which does not exist" % name)
    sizes = {}
    for file in sorted(folder.rglob("*")):
        if not file.is_file():
            continue
        if file.suffix in (".map", ".env", ".ts", ".tsx", ".pem", ".key") or file.name.startswith("."):
            problems.append("%s must not be delivered" % file.relative_to(folder))
        content = file.read_bytes()
        sizes[file.suffix] = sizes.get(file.suffix, 0) + len(gzip.compress(content) if file.suffix in (".js", ".css") else content)
        if file.suffix in (".html", ".js", ".css"):
            for what, pattern in FORBIDDEN.items():
                found = re.search(pattern, content.decode("utf-8"))
                if found:
                    problems.append("%s contains %s: %s" % (file.relative_to(folder), what, found.group(0)))
    print("Sizes, for scripts and styles compressed: %s" % ", ".join("%s %d kB" % (kind, size // 1000) for kind, size in sorted(sizes.items())))
    for problem in problems:
        print("Problem: " + problem)
    if not problems:
        print("The page is complete and contains nothing from development")
    sys.exit(1 if problems else 0)


main()
