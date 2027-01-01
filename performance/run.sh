#!/bin/bash
# Runs one performance test against the isolated environment, measures it and checks the ledger afterwards.
#
#   ./performance/environment.sh up            first
#   ./performance/run.sh <test> [NAME=value]   smoke, reads, payments, visitors, simulations, idempotency, burst or soak
#   ./performance/run.sh reads VISITORS=10 DURATION=60s
#
# The result is in performance/reports/raw, which Git ignores. Every test stays within the quotas of the
# gateway and the limits of the demo.
set -euo pipefail
cd "$(dirname "$0")"

test=${1:-}
[ -n "$test" ] && [ -e "k6/$test.js" ] || { sed -n '2,10p' "$0"; exit 1; }
shift
[ -e .work/env ] || { echo "Start the environment first: ./performance/environment.sh up" >&2; exit 1; }

folder=$PWD/reports/raw/$(date -u +%Y%m%dT%H%M%S)-$test
mkdir -p "$folder"
settings=()
for one in "$@"; do settings+=(-e "$one"); done

result=0
./measure.py "$folder" k6 run --quiet --no-usage-report -e OUT="$folder" -e TEST="$test" -e SETTINGS="$*" \
    ${settings[@]+"${settings[@]}"} "k6/$test.js" || result=1
if [ "${FINANCES:-yes}" = yes ]; then
    ./finances.py "$folder" || result=1
fi
echo "Result: ${folder#"$PWD"/}"
exit $result
