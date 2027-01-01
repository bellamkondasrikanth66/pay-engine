#!/usr/bin/env bash
# Runs a command in a workflow and, if it fails, shows the first failed test and the last lines of its output as the
# reason, so that nobody has to search the log: explain.sh <title> <command> [arguments]
# With SHOW_MEASUREMENTS=true, a success shows what the deployment tests have measured, which they print indented.
#
# What looks like a secret or a color is removed from these lines.
set -uo pipefail

title=$1
shift
output=$(mktemp)

# One line for GitHub, which shows about 4 KB of a message.
message() {
    sed -E \
        -e $'s/\x1b\\[[0-9;]*m//g' \
        -e 's/((password|secret|token|cookie|authorization)[^ =:]*[ ]*[=:][ ]*)[^ ]+/\1***/Ig' \
        -e 's/[0-9a-f]{48,}/***/g' -e 's/%/%25/g' | cut -c 1-300 | awk '{printf "%s%%0A", $0}'
}

"$@" 2>&1 | tee "$output"
code=${PIPESTATUS[0]}
if [ "$code" -ne 0 ] && [ -n "${GITHUB_ACTIONS:-}" ]; then
    # Later failures are often only a consequence of the first one.
    first=$(grep -nE -m 1 '^(FAIL|ERROR): ' "$output" | cut -d : -f 1)
    [ -z "$first" ] || echo "::error title=$title, first failure::$(tail -n "+$first" "$output" | head -n 40 | message | head -c 3500)"
    echo "::error title=$title::$(tail -n 40 "$output" | message | tail -c 3500)"
fi
if [ "$code" -eq 0 ] && [ -n "${GITHUB_ACTIONS:-}" ] && [ "${SHOW_MEASUREMENTS:-}" = true ]; then
    grep -oE '(^|\.\.\. )    [A-Z0-9].*' "$output" | sed -E 's/^(\.\.\. )?    //' | split -l 10 - "$output.part"
    for part in "$output".part*; do
        [ ! -s "$part" ] || echo "::notice title=$title, measured::$(message < "$part" | head -c 3500)"
        rm -f "$part"
    done
fi
rm "$output"
exit "$code"
