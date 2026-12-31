#!/bin/sh
# Creates five made-up customers with virtual money, and payments between them, so that the
# frontend has something to show. docs/frontend/demo-data.md lists everything it creates.
#
#   ./scripts/seed-demo-data.sh            explains what would be created and changes nothing
#   ./scripts/seed-demo-data.sh --apply    creates it in the services that run on this computer
#
# Only the APIs of the services are used, and only on localhost. Financial records are permanent:
# what this creates cannot be deleted again. Running it twice is safe. References and idempotency
# keys are derived from the accounts, so nothing is deposited or paid a second time.
set -eu
cd "$(dirname "$0")/.."

# customer | opening deposit
CUSTOMERS='Alex Morgan|25000.00
Olivia Bennett|15000.00
Ethan Parker|12500.00
Sophia Carter|8000.00
Noah Mitchell|20000.00'

# number | payer | recipient | amount | description | refund reason
# No account makes more than five payments, because the sixth within a minute would be held.
PAYMENTS='1|Alex|Olivia|1250.00|Rent for December|
2|Olivia|Ethan|320.75|Concert tickets|
3|Ethan|Noah|89.90|Team lunch|
4|Noah|Alex|1840.00|Invoice 1042|
5|Sophia|Noah|3600.00|Kitchen renovation|
6|Alex|Ethan|64.20|Shared groceries|
7|Olivia|Sophia|475.00|Workshop fee|
8|Ethan|Olivia|1325.50|Camera equipment|
9|Sophia|Alex|4950.00|Motorcycle|
10|Noah|Sophia|742.35|Travel costs|
11|Alex|Noah|5600.00|Painting|
12|Olivia|Alex|12000.00|Down payment|
13|Ethan|Alex|210.00|Hotel|Paid twice by mistake
14|Noah|Olivia|2380.00|Furniture|
15|Sophia|Ethan|128.45|Books|
16|Alex|Sophia|980.00|Language course|The course was cancelled
17|Noah|Ethan|6250.00|Used car|
18|Ethan|Sophia|455.60|Bike repair|
19|Olivia|Noah|150.00|Birthday present|
20|Alex|Olivia|39.99|Subscription|'

if [ "${1:-}" != --apply ] || [ $# -ne 1 ]; then
    sed -n '2,10p' "$0" | cut -c3-
    printf '\nCustomers and opening deposits in USD:\n'
    echo "$CUSTOMERS" | sed 's/^/  /; s/|/: /'
    printf '\n%s payments between them, and 2 refunds.\n' "$(echo "$PAYMENTS" | wc -l | tr -d ' ')"
    [ $# -eq 0 ] && exit 0 || exit 2
fi
for tool in curl jq openssl; do
    command -v "$tool" > /dev/null || { echo "This script needs $tool." >&2; exit 1; }
done

# A port from the environment, from .env, or the default. The host is always this computer.
address() {
    port=$(printenv "$1" || true)
    [ -n "$port" ] || port=$(sed -n "s/^$1=//p" .env 2> /dev/null | tail -1)
    echo "http://localhost:${port:-$2}"
}
accounts=$(address ACCOUNT_SERVICE_PORT 8081)
payments=$(address PAYMENT_SERVICE_PORT 8082)
ledger=$(address LEDGER_SERVICE_PORT 8083)
fraud=$(address FRAUD_SERVICE_PORT 8084)
gateway=$(address API_GATEWAY_PORT 8080)

for service in "$accounts" "$payments" "$ledger" "$fraud" "$gateway"; do
    if ! curl -sf -m 5 -o /dev/null "$service/actuator/health/readiness"; then
        echo "$service is not ready. Start the account, ledger, fraud and payment service and the gateway." >&2
        exit 1
    fi
done

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir "$tmp/people"

# call <method> <url> [json] [idempotency key]: sets $status and $body. Repeats the same request
# if there was no answer or the service was busy. Only requests that are safe to repeat have a key.
call() {
    attempt=1
    while :; do
        set -- "$1" "$2" "${3:-}" "${4:-}"
        status=$(curl -s -m 30 -X "$1" "$2" -o "$tmp/body" -D "$tmp/headers" -w '%{http_code}' \
            -H 'Accept: application/json' ${3:+-H 'Content-Type: application/json' --data "$3"} \
            ${4:+-H "Idempotency-Key: $4"}) || status=000
        body=$(cat "$tmp/body" 2> /dev/null || true)
        case "$status" in 000 | 429 | 502 | 503 | 504) ;; *) return 0 ;; esac
        if [ "$attempt" -ge 8 ] || { [ "$1" = POST ] && [ -z "${4:-}" ]; }; then
            return 0
        fi
        wait=$(tr -d '\r' < "$tmp/headers" | sed -n 's/^[Rr]etry-[Aa]fter: *\([0-9]\{1,2\}\)$/\1/p')
        sleep "${wait:-2}"
        attempt=$((attempt + 1))
    done
}

fail() {
    echo "$1 (status $status): $(echo "$body" | jq -r '.detail // .code // empty' 2> /dev/null || true)" >&2
    echo "Nothing is lost. Run this script again to continue where it stopped." >&2
    exit 1
}

get() { echo "$body" | jq -r "$1"; }

# The same text always becomes the same UUID.
uuid_of() {
    printf %s "$1" | openssl dgst -sha256 | sed -E \
        's/.*([0-9a-f]{8})([0-9a-f]{4})([0-9a-f]{3})([0-9a-f]{3})([0-9a-f]{12})[0-9a-f]{34}$/\1-\2-8\3-8\4-\5/'
}

# find_account <name> <local part of the address>: the oldest account of the demo customer. Another
# customer with the same name has another address and is left alone.
find_account() {
    call GET "$accounts/api/v1/accounts?size=100&search=$(printf %s "$1" | jq -sRr @uri)"
    [ "$status" = 200 ] || fail "The accounts could not be read"
    for pair in $(get '.content | sort_by(.createdAt)[] | "\(.id)/\(.customerId)"'); do
        call GET "$accounts/api/v1/customers/${pair#*/}"
        [ "$status" = 200 ] || fail "A customer could not be read"
        if get .email | grep -Eqx "$2(\+[0-9]+)?@demo\.example\.com"; then
            account=${pair%/*}
            return 0
        fi
    done
    return 1
}

open_account() {
    find_account "$1" "$2" && return 0
    # If an earlier run ended between customer and account, its address is taken by a customer
    # that no API can find. The next address then takes its place.
    address=$2@demo.example.com
    number=2
    while :; do
        call POST "$accounts/api/v1/customers" "$(jq -nc --arg first "${1% *}" --arg last "${1#* }" \
            --arg email "$address" '{firstName: $first, lastName: $last, email: $email}')"
        [ "$status" = 409 ] && [ "$number" -le 9 ] || break
        address=$2+$number@demo.example.com
        number=$((number + 1))
    done
    [ "$status" = 201 ] || fail "The customer $1 could not be created"
    call POST "$accounts/api/v1/accounts" "$(jq -nc --arg id "$(get .id)" \
        '{customerId: $id, accountType: "CHECKING", currency: "USD"}')"
    [ "$status" = 201 ] || fail "The account of $1 could not be created"
    account=$(get .id)
}

cents() { get "$1 * 100 | round"; }

dollars() { printf '$%d.%02d' $(($1 / 100)) $(($1 % 100)); }

integrity() {
    call GET "$ledger/internal/v1/ledger/verification/integrity"
    [ "$status" = 200 ] || fail "The ledger could not be verified"
    if [ "$(get '(.balanceDiscrepancies + .unbalancedTransactions + .negativeBalances | length) == 0
            and .systemFunding == .customerLiabilities')" != true ]; then
        echo "The ledger does not agree with itself. Look at $ledger/internal/v1/ledger/verification/integrity" >&2
        exit 1
    fi
    funding=$(cents .systemFunding)
}

integrity
before=$funding
added=0
total=0

echo "Accounts"
while IFS='|' read -r name amount; do
    first=${name% *}
    open_account "$name" "$(echo "$name" | tr 'A-Z ' 'a-z.')"
    echo "$account" > "$tmp/people/$first"

    call POST "$ledger/internal/v1/ledger/accounts" "{\"accountId\": \"$account\"}" "wallet-$account"
    case "$status" in 200 | 201) ;; *) fail "The wallet of $name could not be opened" ;; esac

    reference=$(uuid_of "payengine-demo-deposit/$account")
    call POST "$ledger/internal/v1/ledger/deposits" "$(printf \
        '{"accountId": "%s", "amount": %s, "currency": "USD", "referenceId": "%s", "description": "Opening deposit (demo)"}' \
        "$account" "$amount" "$reference")" "demo-deposit-$account"
    [ "$status" = 201 ] || fail "The deposit for $name was not made"
    expected=$(echo "$amount" | tr -d .)
    total=$((total + expected))
    note='already there'
    if ! grep -qi '^idempotent-replayed: *true' "$tmp/headers"; then
        added=$((added + expected))
        note=deposited
    fi

    # The journal decides, not the answer to the deposit.
    call GET "$ledger/internal/v1/ledger/postings/$reference"
    [ "$status" = 200 ] && [ "$(cents .amount)" = "$expected" ] && [ "$(get .type)" = DEPOSIT ] \
        && [ "$(get '[.entries[].accountId | select(. != null)] | join(",")')" = "$account" ] \
        || fail "The deposit for $name is not in the journal as expected"
    printf '  %-15s %s  %s %s\n' "$name" "$account" "$(dollars "$expected")" "$note"
done <<EOF
$CUSTOMERS
EOF

integrity
if [ $((funding - before)) -ne "$added" ]; then
    echo "The ledger's funding grew by $(dollars $((funding - before))), but this run deposited" \
        "$(dollars "$added"). Something else deposited money at the same time, or a repeated request" \
        "had been processed before." >&2
fi

echo "Payments, through the gateway"
while IFS='|' read -r number payer recipient amount description reason; do
    source=$(cat "$tmp/people/$payer")
    call POST "$gateway/api/v1/payments" "$(jq -nc --arg from "$source" --arg to "$(cat "$tmp/people/$recipient")" \
        --arg amount "$amount" --arg text "$description" '{sourceAccountId: $from, destinationAccountId: $to,
            amount: $amount, currency: "USD", description: $text}')" "demo-payment-$number-$source"
    # A payment that was refused is an answer as well, and the services keep it.
    id=$(get '.id // .payment.id // empty' 2> /dev/null || true)
    [ -n "$id" ] || fail "Payment $number was not accepted"

    tries=0
    while :; do
        call GET "$gateway/api/v1/payments/$id"
        [ "$status" = 200 ] || fail "Payment $number could not be read"
        result=$(get .status)
        case "$result" in INITIATED | VALIDATING | PROCESSING | PENDING_CONFIRMATION | RETRY_SCHEDULED) ;; *) break ;; esac
        tries=$((tries + 1))
        [ "$tries" -lt 15 ] || break
        sleep 2
    done

    if [ -n "$reason" ] && [ "$result" = COMPLETED ]; then
        call POST "$gateway/api/v1/payments/$id/refund" "$(jq -nc --arg reason "$reason" '{reason: $reason}')" \
            "demo-refund-$number-$source"
        case "$status" in 200 | 201 | 202) ;; *) fail "Payment $number was not refunded" ;; esac
        call GET "$gateway/api/v1/payments/$id"
        result=$(get .status)
    fi
    printf '  %2d  %-7s to %-7s %10s  %s\n' "$number" "$payer" "$recipient" "$amount" "$result"
done <<EOF
$PAYMENTS
EOF

integrity
query=$(for file in "$tmp"/people/*; do printf 'accountId=%s&' "$(cat "$file")"; done)
call GET "$ledger/api/v1/ledger/balances?${query%&}"
[ "$status" = 200 ] || fail "The balances could not be read"
balances=$(cents 'map(.balance) | add')

echo "Funding"
echo "  Opening deposits in the journal: $(dollars "$total"), of which this run added $(dollars "$added")"
echo "  Balances of the five accounts:   $(dollars "$balances")"
if [ "$balances" -ne "$total" ]; then
    echo "  They differ because these accounts exchanged money with others, or were funded elsewhere."
fi
echo "  The ledger is consistent: balances, journal and funding agree."
