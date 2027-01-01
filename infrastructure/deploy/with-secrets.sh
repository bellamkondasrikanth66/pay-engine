#!/bin/sh
# Runs a command with each mounted secret as an environment variable of its name, for programs that cannot
# read files themselves. Only this process sees them: "docker inspect" shows nothing.
#
#   with-secrets.sh <command> [arguments]
set -eu

for file in /run/secrets/*; do
    [ -f "$file" ] || { echo "No secrets are mounted" >&2; exit 1; }
    value=$(cat "$file")
    [ -n "$value" ] || { echo "The secret $(basename "$file") is empty" >&2; exit 1; }
    export "$(basename "$file")=$value"
done
unset value
exec "$@"
