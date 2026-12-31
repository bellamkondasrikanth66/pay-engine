#!/bin/bash
# Runs the browser tests in frontend/e2e/backend against real services in an environment of their
# own: a separate Compose project with its own ports, passwords and volumes, which is removed again
# at the end. Nothing in the development environment is read or changed.
#
#   ./scripts/test-frontend-with-services.sh
#
# Needs Docker, a JDK, Node.js and a few gigabytes of free memory. Port 5173 has to be free.
set -euo pipefail
cd "$(dirname "$0")/.."

project=payengine-frontend-e2e
work=$(mktemp -d)
pids=()

compose() { docker compose --project-name "$project" --env-file "$work/env" "$@"; }

clean_up() {
    status=$?
    trap - EXIT
    echo "Removing the test environment"
    [ ${#pids[@]} -eq 0 ] || kill "${pids[@]}" 2> /dev/null || true
    wait 2> /dev/null || true
    compose down --volumes > /dev/null 2>&1 || echo "Compose project $project could not be removed." >&2
    if [ "$status" -eq 0 ]; then rm -rf "$work"; else echo "The logs are in $work"; fi
    exit "$status"
}

if [ -n "$(docker ps --all --quiet --filter "label=com.docker.compose.project=$project")" ]; then
    echo "The Compose project $project exists already. Is this script running twice?" >&2
    exit 1
fi

# Variables of the shell would win over the file, and could name the development environment.
while IFS='=' read -r name _; do
    case "$name" in '' | '#'*) ;; *) unset "$name" ;; esac
done < .env.example

umask 077
while IFS= read -r line; do
    case "$line" in
        *=change-me) echo "${line%%=*}=$(openssl rand -hex 24)" ;;
        *) echo "$line" ;;
    esac
done < .env.example | sed -E '
    s/^(POSTGRES_PORT)=.*/\1=15432/
    s/^(KAFKA_PORT)=.*/\1=19092/
    s/^(KAFKA_BOOTSTRAP_SERVERS)=.*/\1=localhost:19092/
    s/^(REDIS_PORT)=.*/\1=16379/
    s/(localhost:|_SERVICE_PORT=|GATEWAY_PORT=)808/\11808/' > "$work/env"
trap clean_up EXIT

echo "Building the services"
./mvnw -q package -DskipTests

echo "Starting PostgreSQL, Kafka and Redis"
compose up --detach --wait postgres kafka redis > /dev/null 2>&1
compose exec -T kafka sh /opt/payengine/create-topics.sh > /dev/null 2>&1

set -a
# shellcheck source=/dev/null
source "$work/env"
set +a

start() {
    java -Xmx180m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -jar "services/$1/target/$1-0.1.0-SNAPSHOT.jar" \
        > "$work/$1.log" 2>&1 &
    pids+=($!)
}

ready() {
    for _ in $(seq 120); do
        curl -sf -m 2 -o /dev/null "http://localhost:$2/actuator/health/readiness" && return 0
        sleep 1
    done
    echo "$1 did not start" >&2
    return 1
}

# Not all at once, because every start needs a lot of the processor.
echo "Starting the services"
start account-service && start ledger-service && start fraud-service
ready account-service 18081 && ready ledger-service 18083 && ready fraud-service 18084
start payment-service && start notification-service
ready payment-service 18082 && ready notification-service 18085
start reconciliation-service && start api-gateway
ready reconciliation-service 18086 && ready api-gateway 18080

./scripts/seed-demo-data.sh --apply
echo "Repeating it, which must not add anything"
./scripts/seed-demo-data.sh --apply | tee "$work/repeated" | grep 'this run added \$0\.00'
grep 'of which 4 are unread' "$work/repeated"

cd frontend
E2E_GATEWAY_URL=http://localhost:18080 npm run e2e:backend
