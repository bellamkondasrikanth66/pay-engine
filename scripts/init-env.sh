#!/bin/sh
# Creates .env from .env.example with random local passwords. If .env already exists,
# only adds the settings it is missing; existing lines are never changed.
set -eu
umask 077
cd "$(dirname "$0")/.."

tmp=$(mktemp ./.env.XXXXXX)
trap 'rm -f "$tmp"' EXIT

with_password() {
    case "$1" in
        # Each service has a working folder of its own, so this has to be a complete path.
        LOG_DIRECTORY=*) printf 'LOG_DIRECTORY="%s/logs"\n' "$PWD" ;;
        *=change-me) printf '%s=%s\n' "${1%%=*}" "$(openssl rand -hex 24)" ;;
        *) printf '%s\n' "$1" ;;
    esac
}

if [ ! -e .env ]; then
    while IFS= read -r line; do
        with_password "$line"
    done < .env.example > "$tmp"
    mv "$tmp" .env
    echo "Created .env with random local passwords."
    exit 0
fi

cp .env "$tmp"
added=
while IFS= read -r line; do
    case "$line" in
        '' | '#'*) continue ;;
    esac
    name=${line%%=*}
    if ! grep -q "^$name=" .env; then
        # Start on a new line even if .env does not end with one.
        [ -n "$added" ] || printf '\n# Added by scripts/init-env.sh\n' >> "$tmp"
        with_password "$line" >> "$tmp"
        added="$added $name"
    fi
done < .env.example

if [ -z "$added" ]; then
    echo ".env is already complete; nothing was changed."
else
    mv "$tmp" .env
    echo "Added to .env:$added"
fi
