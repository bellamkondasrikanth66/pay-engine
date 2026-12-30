#!/bin/sh
# Creates .env from .env.example with random local passwords. Never overwrites .env.
set -eu
umask 077
cd "$(dirname "$0")/.."

if [ -e .env ]; then
    echo ".env already exists; leaving it unchanged."
    exit 0
fi

tmp=$(mktemp ./.env.XXXXXX)
trap 'rm -f "$tmp"' EXIT
while IFS= read -r line; do
    case "$line" in
        *=change-me) printf '%s=%s\n' "${line%%=*}" "$(openssl rand -hex 24)" ;;
        *) printf '%s\n' "$line" ;;
    esac
done < .env.example > "$tmp"
mv "$tmp" .env
echo "Created .env with random local passwords."
