#!/usr/bin/env bash
# Measures how much of the Java code the backend tests use, after "./mvnw -Pcoverage clean verify".
#
#   ./scripts/ci/coverage.sh [folder for the report]
#
# All modules are measured together, so that the tests of a service count for the libraries that it uses.
set -euo pipefail
cd "$(dirname "$0")/../.."

report=${1:-target/coverage}
version=$(sed -n 's#.*<jacoco.version>\(.*\)</jacoco.version>.*#\1#p' pom.xml)
mkdir -p "$report"
./mvnw --batch-mode --quiet --non-recursive dependency:copy -DoutputDirectory="$PWD/target/tools" \
    -Dartifact="org.jacoco:org.jacoco.cli:$version:jar:nodeps"

arguments=()
for module in libs/* services/*; do
    [ ! -e "$module/target/jacoco.exec" ] || arguments+=("$module/target/jacoco.exec")
done
[ ${#arguments[@]} -gt 0 ] || { echo "No test has recorded anything. Was the profile \"coverage\" used?" >&2; exit 1; }
for module in libs/* services/*; do
    [ ! -d "$module/target/classes" ] || arguments+=(--classfiles "$module/target/classes" --sourcefiles "$module/src/main/java")
done
java -jar "target/tools/org.jacoco.cli-$version-nodeps.jar" report "${arguments[@]}" \
    --name PayEngine --csv "$report/coverage.csv" --html "$report/html" > /dev/null

python3 - "$report/coverage.csv" <<'PROGRAM'
import csv
import os
import sys

counts = {}
with open(sys.argv[1], newline="") as file:
    for row in csv.DictReader(file):
        # com.payengine.<part>
        part = ".".join(row["PACKAGE"].split(".")[:3])
        for name in (part, "Together"):
            one = counts.setdefault(name, dict.fromkeys(("LINE", "BRANCH"), (0, 0)))
            for kind in one:
                missed, covered = one[kind]
                one[kind] = missed + int(row[kind + "_MISSED"]), covered + int(row[kind + "_COVERED"])


def share(pair):
    return "%.1f %%" % (100 * pair[1] / sum(pair)) if sum(pair) else "-"


lines = ["### Coverage of the backend, measured with JaCoCo", "", "| Package | Lines | Branches |", "|---|---:|---:|"]
together = counts.pop("Together")
for name, one in sorted(counts.items()) + [("**Together**", together)]:
    lines.append("| %s | %s of %d | %s of %d |" % (name, share(one["LINE"]), sum(one["LINE"]), share(one["BRANCH"]), sum(one["BRANCH"])))
text = "\n".join(lines) + "\n"
print(text)
if os.environ.get("GITHUB_STEP_SUMMARY"):
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
        summary.write(text)
if os.environ.get("GITHUB_ACTIONS"):
    print("::notice title=Backend coverage::Lines %s, branches %s" % (share(together["LINE"]), share(together["BRANCH"])))
PROGRAM
