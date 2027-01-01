#!/bin/bash
# Test 7: stops one part of the isolated environment after the other, under a light load. Waits each time
# until the alert fires, starts the part again, and waits until the alert ends and all payments are finished.
#
#   ./performance/environment.sh up monitoring
#   ./performance/failures.sh [redis kafka ledger-service fraud-service notification-service]
set -euo pipefail
cd "$(dirname "$0")"

[ -e .work/env ] || { echo "Start the environment first: ./performance/environment.sh up monitoring" >&2; exit 1; }
prometheus=http://localhost:19090
[ $# -gt 0 ] || set -- redis kafka ledger-service fraud-service notification-service
folder=$PWD/reports/raw/$(date -u +%Y%m%dT%H%M%S)-failures
mkdir -p "$folder"

ask() {
    curl -sf -m 5 "$prometheus/api/v1/query" --data-urlencode "query=$1" |
        python3 -c 'import json,sys; r=json.load(sys.stdin)["data"]["result"]; print(r[0]["value"][1] if r else "none")'
}

# An outage has consequences of its own. Only the alert that names the cause is waited for.
alert() {
    case "$1" in
        redis) echo 'alertname="RedisUnavailable"' ;;
        kafka) echo 'alertname="EventsNotPublished"' ;;
        *) echo "alertname=\"ServiceDown\",service=\"$1\"" ;;
    esac
}

# wait_for <seconds> <query> <condition of test>: prints how long it took
wait_for() {
    local began=$SECONDS value
    while [ $((SECONDS - began)) -lt "$1" ]; do
        value=$(ask "$2" || echo none)
        if [ "$value" != none ] && test "${value%.*}" "${@:3}"; then echo $((SECONDS - began)); return; fi
        sleep 3
    done
    echo "more than $1"
}

result=0
for part in "$@"; do
    echo "== $part"
    k6 run --quiet --no-usage-report -e DURATION=12m -e TEST="failures-$part" -e OUT="$folder" k6/failures.js \
        > "$folder/$part.txt" 2>&1 &
    load=$!
    sleep 40
    firing="count(ALERTS{alertstate=\"firing\",$(alert "$part")}) or vector(0)"
    ./environment.sh stop "$part" > /dev/null 2>&1
    echo "  seconds from the outage to the alert:       $(wait_for 420 "$firing" -gt 0)"
    echo "  all firing alerts: $(curl -s "$prometheus/api/v1/alerts" | python3 -c '
import json, sys
print(", ".join(sorted({a["labels"]["alertname"] + " " + a["labels"].get("service", a["labels"].get("target", ""))
                        for a in json.load(sys.stdin)["data"]["alerts"] if a["state"] == "firing"})))')"
    open=$(ask 'sum(payengine_recovery_unresolved{state="AUTOMATIC"})')
    waiting=$(ask 'sum(payengine_outbox_pending)')
    echo "  unfinished payments: $open, events waiting in the outbox: $waiting"
    ./environment.sh start "$part" > /dev/null 2>&1
    echo "  seconds from the start to the end of the alert: $(wait_for 420 "$firing" -eq 0)"
    echo "  seconds until no payment was unfinished:    $(wait_for 420 'sum(payengine_recovery_unresolved{state="AUTOMATIC"})' -eq 0)"
    kill -INT "$load" 2> /dev/null || true
    wait "$load" || true
    grep -E "^ +(payments|api_requests\{|problems|FAILED|No unexpected)" "$folder/$part.txt" || true
    grep -qE "^ *problems +0 " "$folder/$part.txt" || result=1
done
./finances.py "$folder" || result=1
echo "Result: ${folder#"$PWD"/}"
exit $result
