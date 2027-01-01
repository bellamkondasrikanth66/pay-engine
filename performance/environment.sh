#!/bin/bash
# An isolated copy of PayEngine for performance tests: a separate Compose project with its own ports,
# passwords and volumes. Nothing of the development environment is read or changed. See README.md.
#
#   ./performance/environment.sh up [none|monitoring|full]   starts it, by default without monitoring
#   ./performance/environment.sh monitoring <profile|none>   changes the monitoring only
#   ./performance/environment.sh stop|start <service>        one service, or postgres, kafka, redis
#   ./performance/environment.sh sql <database> <query>      for example ledger_db
#   ./performance/environment.sh down                        removes everything, including all records
set -euo pipefail
cd "$(dirname "$0")/.."

project=payengine-performance
work=$PWD/performance/.work
# Where the services were built. The default is this repository.
jars=${PAYENGINE_JARS:-$PWD}
services="account-service ledger-service fraud-service payment-service notification-service reconciliation-service api-gateway"

# Variables of the shell would win over the file, and could name the development environment.
while IFS='=' read -r name _; do
    case "$name" in '' | '#'*) ;; *) unset "$name" ;; esac
done < .env.example

compose() { docker compose --project-name "$project" --env-file "$work/env" "$@"; }

monitoring() {
    OBSERVABILITY_PROJECT=$project-monitoring PROMETHEUS_TARGETS=$PWD/performance/targets.yml \
        LOG_DIRECTORY=$work/logs GRAFANA_PORT=13000 PROMETHEUS_PORT=19090 ALERTMANAGER_PORT=19093 \
        TEMPO_OTLP_PORT=14318 docker compose --env-file "$work/env" \
        -f infrastructure/observability/compose.yml "$@"
}

port() {
    case "$1" in
        api-gateway) echo 18080 ;; account-service) echo 18081 ;; payment-service) echo 18082 ;;
        ledger-service) echo 18083 ;; fraud-service) echo 18084 ;; notification-service) echo 18085 ;;
        reconciliation-service) echo 18086 ;; *) echo "Unknown service: $1" >&2; exit 1 ;;
    esac
}

configure() {
    umask 077
    mkdir -p "$work/logs"
    [ -e "$work/env" ] && return
    while IFS= read -r line; do
        case "$line" in
            *=change-me) echo "${line%%=*}=$(openssl rand -hex 24)" ;;
            LOG_DIRECTORY=*) echo "LOG_DIRECTORY=\"$work/logs\"" ;;
            *) echo "$line" ;;
        esac
    done < .env.example | sed -E '
        s/^(POSTGRES_PORT)=.*/\1=15432/
        s/^(KAFKA_PORT)=.*/\1=19092/
        s/^(KAFKA_BOOTSTRAP_SERVERS)=.*/\1=localhost:19092/
        s/^(REDIS_PORT)=.*/\1=16379/
        s/(localhost:|_SERVICE_PORT=|GATEWAY_PORT=)808/\11808/' > "$work/env"
    # All visitors of a test have the same address, so these two limits would stop it at once. Every
    # other limit and every protection stays as it is.
    printf 'DEMO_LAUNCHES_PER_HOUR=2000\nDEMO_RESETS_PER_HOUR=2000\n' >> "$work/env"
}

launch() {
    (
        set -a
        # shellcheck source=/dev/null
        source "$work/env"
        if [ -e "$work/traced" ]; then
            SPRING_PROFILES_ACTIVE=observability
            TRACING_ENDPOINT=http://localhost:14318/v1/traces
            TRACING_SAMPLING_PROBABILITY=${SAMPLING:-0.1}
        fi
        set +a
        # The same limits that the documentation recommends for this computer.
        exec nohup java -Xmx180m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 \
            -jar "$jars/services/$1/target/$1-0.1.0-SNAPSHOT.jar" > "$work/$1.out" 2>&1 < /dev/null
    ) &
    echo $! > "$work/$1.pid"
}

ready() {
    for _ in $(seq 240); do
        curl -sf -m 2 -o /dev/null "http://localhost:$(port "$1")/actuator/health/readiness" && return 0
        kill -0 "$(cat "$work/$1.pid")" 2> /dev/null || break
        sleep 0.5
    done
    echo "$1 did not start. Its output is in $work/$1.out" >&2
    return 1
}

halt() {
    [ -e "$work/$1.pid" ] || return 0
    local pid
    pid=$(cat "$work/$1.pid")
    kill "$pid" 2> /dev/null || true
    while kill -0 "$pid" 2> /dev/null; do sleep 0.2; done
    rm -f "$work/$1.pid"
}

start_services() {
    # Not all at once, because every start needs a lot of the processor.
    local began=$SECONDS
    for group in "account-service ledger-service fraud-service" "payment-service notification-service" \
        "reconciliation-service api-gateway"; do
        for service in $group; do launch "$service"; done
        for service in $group; do ready "$service"; done
    done
    echo "All services are ready after $((SECONDS - began)) seconds"
}

set_monitoring() {
    case "$1" in
        none) monitoring --profile full down 2> /dev/null ;;
        monitoring | full) monitoring --profile "$1" up --detach --wait 2> "$work/monitoring.out" ||
            { tail -5 "$work/monitoring.out" >&2; exit 1; } ;;
        *) echo "Choose none, monitoring or full" >&2; exit 1 ;;
    esac
    # The services send traces and write log files only if somebody collects them.
    if [ "$1" = full ]; then touch "$work/traced"; else rm -f "$work/traced"; fi
}

case "${1:-}" in
    up)
        configure
        compose up --detach --wait postgres kafka redis > "$work/compose.out" 2>&1 ||
            { tail -5 "$work/compose.out" >&2; exit 1; }
        compose exec -T kafka sh /opt/payengine/create-topics.sh > /dev/null 2>&1
        set_monitoring "${2:-none}"
        start_services
        ;;
    monitoring) set_monitoring "${2:?none, monitoring or full}" ;;
    restart) for service in $services; do halt "$service"; done; start_services ;;
    stop) case "${2:?a service}" in postgres | kafka | redis) compose stop "$2" ;; *) halt "$2" ;; esac ;;
    start) case "${2:?a service}" in
        postgres | kafka | redis) compose start --wait "$2" ;;
        *) launch "$2"; ready "$2" ;;
    esac ;;
    sql) compose exec -T postgres psql -U postgres -d "${2:?a database}" -v ON_ERROR_STOP=1 -At -F ' ' -c "${3:?a query}" ;;
    down)
        [ -d "$work" ] || { echo "There is nothing to remove"; exit 0; }
        for service in $services; do halt "$service"; done
        monitoring --profile full down --volumes > /dev/null 2>&1
        compose down --volumes > /dev/null 2>&1
        rm -rf "$work"
        echo "The environment is removed"
        ;;
    *) sed -n '2,10p' "$0"; exit 1 ;;
esac
