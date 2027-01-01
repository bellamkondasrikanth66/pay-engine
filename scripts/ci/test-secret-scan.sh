#!/usr/bin/env bash
# Proves that the search for secrets finds what it should: test-secret-scan.sh
# The examples are random, are created for this test only and disappear again. gitleaks has to be installed.
set -euo pipefail
cd "$(dirname "$0")/../.."

work=$(mktemp -d)
trap 'rm -r "$work"' EXIT
# Ends with 0 if nothing was found, with 3 if something was, and with something else if the program has failed.
scan() {
    gitleaks dir --config .gitleaks.toml --no-banner --redact --log-level error --exit-code 3 "$1" > /dev/null 2>&1
}

mkdir "$work/clean" "$work/found"
cat > "$work/clean/settings.env" <<'EXAMPLE'
DEPLOY_PROJECT=payengine-deploy
POSTGRES_ADMIN_PASSWORD_FILE=/run/secrets/POSTGRES_ADMIN_PASSWORD
commit 3d3c42e5aac5ba805825da76410c181273ba90b1
EXAMPLE
scan "$work/clean" || { echo "A file without a secret was reported" >&2; exit 1; }

random() { openssl rand -base64 90 | tr -dc 'A-Za-z0-9' | cut -c "1-$1"; }
openssl rand -hex 24 > "$work/found/a-generated-secret"
echo "PAYMENT_DB_PASSWORD=$(openssl rand -hex 24)" > "$work/found/a-settings-file.env"
echo "token: ghp_$(random 36)" > "$work/found/a-token-of-github.yml"
echo "aws_access_key_id = AKIA$(LC_ALL=C tr -dc 'A-Z2-7' < <(openssl rand 4000) | cut -c 1-16)" > "$work/found/a-key-of-aws.ini"
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$work/found/a-private-key.pem" 2> /dev/null
failed=0
for file in "$work"/found/*; do
    mkdir -p "$work/one"
    cp "$file" "$work/one/"
    code=0
    scan "$work/one" || code=$?
    if [ "$code" -eq 3 ]; then
        echo "Found: $(basename "$file")"
    else
        echo "Not found: $(basename "$file"), exit code $code" >&2
        failed=1
    fi
    rm -r "$work/one"
done
exit $failed
