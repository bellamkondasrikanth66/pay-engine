#!/usr/bin/env bash
# Runs a command in a workflow and, if it fails, shows the last lines of its output as the reason, so that nobody has
# to search the log: explain.sh <title> <command> [arguments]
#
# What looks like a secret or a color is removed from these lines.
set -uo pipefail

title=$1
shift
output=$(mktemp)
"$@" 2>&1 | tee "$output"
code=${PIPESTATUS[0]}
if [ "$code" -ne 0 ] && [ -n "${GITHUB_ACTIONS:-}" ]; then
    reason=$(tail -n 40 "$output" | sed -E \
        -e $'s/\x1b\\[[0-9;]*m//g' \
        -e 's/((password|secret|token|cookie|authorization)[^ =:]*[ ]*[=:][ ]*)[^ ]+/\1***/Ig' \
        -e 's/[0-9a-f]{48,}/***/g' -e 's/%/%25/g' | cut -c 1-300 | awk '{printf "%s%%0A", $0}' | tail -c 3500)
    echo "::error title=$title::$reason"
fi
rm "$output"
exit "$code"
