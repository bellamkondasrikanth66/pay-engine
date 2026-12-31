#!/bin/sh
# Registers the report of a ledger test run as evidence that its transactions are test data.
# Needed only if a test has published events to the development broker by mistake.
#
#   ./scripts/register-test-run.sh <TEST-....xml> <commit that was tested>
#
# The database reads the posted transactions from the report itself and keeps them permanently.
# This classifies nothing: an operator still has to decide about every single case.
set -eu

if [ $# -ne 2 ] || [ ! -r "$1" ]; then
    sed -n '2,8p' "$0" >&2
    exit 2
fi
report=$(cd "$(dirname "$1")" && pwd)/$(basename "$1")
cd "$(dirname "$0")/.."
if ! commit=$(git rev-parse --verify --quiet "$2^{commit}"); then
    echo "The commit $2 does not exist in this repository." >&2
    exit 2
fi

# The report can be larger than an argument may be, so it becomes a part of the input.
{
    printf "SELECT register_test_run(convert_from(decode('"
    base64 < "$report" | tr -d '\n'
    printf "', 'base64'), 'UTF8'), :'name', :'commit', :'registrar') AS run_id \\\\gset\n"
    printf "SELECT id, test_class, started_at, registered_at, (SELECT count(*) FROM test_run_postings\n"
    printf "    WHERE test_run_id = id) AS transactions FROM test_runs WHERE id = :'run_id';\n"
} | docker compose exec -T postgres sh -euc '
exec psql --quiet --expanded --set ON_ERROR_STOP=1 --set name="$1" --set commit="$2" --set registrar="$3" \
    --username "$RECONCILIATION_DB_OWNER_USER" --dbname "$RECONCILIATION_DB_NAME"
' register "$(basename "$report")" "$commit" "$(id -un)"
