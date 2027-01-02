#!/usr/bin/env bash
# Tests the containers in a deployment that exists only for this, with its own settings, secrets, ports,
# networks and volumes. See docs/deployment/testing.md.
#
#   configuration    the settings, the Compose files, the rules for releases and backups; starts nothing (1 minute)
#   scenarios        builds and starts everything, uses it, and breaks its parts (about 15 minutes)
#   monitoring       the same deployment with Prometheus, Alertmanager and Grafana (about 7 minutes)
#   full-monitoring  also with traces and logs, which needs 1 GB more (about 5 minutes)
#   browser          the browser tests for visitors and simulations against the deployment (about 3 minutes)
#   releases         deploys releases, returns to older ones and restores a backup (about 20 minutes)
#   delete           deletes the test deployment
#
# About 3 GB of memory must be free for Docker, so stop another deployment first. TEST_HOME chooses the
# folder of the settings, by default .deploy-test/. The deployment remains until "delete".
set -euo pipefail
cd "$(dirname "$0")/.."
export DEPLOY_HOME=${TEST_HOME:-$PWD/.deploy-test}
tests=infrastructure/deploy/tests

# The limits for visitors would end these tests after a few minutes, because all of them have the same
# address and some never leave.
prepare() {
    if [ ! -e "$DEPLOY_HOME/settings.env" ]; then
        mkdir -p "$DEPLOY_HOME"
        chmod 700 "$DEPLOY_HOME"
        sed -E \
            -e 's/^(DEPLOY_PROJECT)=.*/\1=payengine-deploy-test/' \
            -e 's/^(WEB_PORT)=.*/\1=18443/' \
            -e 's#^(PUBLIC_ORIGIN)=.*#\1=https://localhost:18443#' \
            -e 's#^(EDGE_SUBNET)=.*#\1=172.31.84.0/28#' \
            -e 's#^(PUBLIC_SUBNET)=.*#\1=172.31.84.16/28#' \
            -e 's#^(RELEASE_REGISTRY)=.*#\1=localhost:5055/payengine#' \
            -e 's/^(DEMO_(LAUNCHES|RESETS)_PER_HOUR)=.*/\1=2000/' \
            -e 's/^(DEMO_MAX_ACTIVE)=.*/\1=40/' \
            -e 's/^(DEMO_MAX_STORED)=.*/\1=200/' \
            -e 's/^(GRAFANA_PORT)=.*/\1=13001/' \
            -e 's/^(PROMETHEUS_PORT)=.*/\1=19091/' \
            -e 's/^(ALERTMANAGER_PORT)=.*/\1=19094/' \
            .env.deploy.example > "$DEPLOY_HOME/settings.env"
    fi
    ./scripts/deploy-local.sh init
}

# A registry that only this computer can reach. It forgets its images when it is deleted.
registry() {
    export RELEASE_REGISTRY=localhost:5055/payengine
    docker start payengine-test-registry 2> /dev/null ||
        docker run --detach --name payengine-test-registry --publish 127.0.0.1:5055:5000 --memory 512m \
            registry:3@sha256:b16f50434f3fc0f545c4b340b166b0d80f229c027859729bff1407396d006586
    for _ in $(seq 30); do
        curl --silent --fail http://localhost:5055/v2/ > /dev/null && return
        sleep 0.5
    done
    echo "The registry does not answer" >&2
    return 1
}

start() {
    prepare
    ./scripts/deploy-local.sh build
    ./scripts/deploy-local.sh start
}

# Runs parts that do not influence each other at the same time, and shows their output in order.
together() {
    local file=$1 folder one failed=0 processes=()
    shift
    folder=$(mktemp -d)
    for one in "$@"; do
        # shellcheck disable=SC2086
        python3 "$tests/$file" $one > "$folder/${#processes[@]}" 2>&1 &
        processes+=($!)
    done
    for one in "${!processes[@]}"; do
        wait "${processes[$one]}" || failed=1
        cat "$folder/$one"
    done
    rm -r "$folder"
    return $failed
}

# What is needed to understand a failure on a computer that disappears afterwards
diagnose() {
    local one
    echo "The last problems that the gateway has seen:"
    docker logs --tail 3000 payengine-deploy-test-api-gateway-1 2> /dev/null |
        grep -E '"level":"(WARN|ERROR)"' | tail -n 8 | cut -c 1-500 || true
    echo "The containers after the failure:"
    docker ps --all --filter "label=com.docker.compose.project=payengine-deploy-test" --format '{{.Names}}: {{.Status}}'
    for one in $(docker ps --all --quiet --filter "label=com.docker.compose.project=payengine-deploy-test"); do
        case "$(docker inspect --format '{{.State.Status}} {{if .State.Health}}{{.State.Health.Status}}{{end}} {{.State.ExitCode}}' "$one")" in
            "running healthy 0" | "exited  0") continue ;;
        esac
        docker inspect --format '{{.Name}}: exit code {{.State.ExitCode}}, without memory: {{.State.OOMKilled}}, {{.State.Error}}' "$one"
        docker logs --tail 12 "$one" 2>&1 | cut -c 1-400
    done
}

case "${1:-}" in
    configuration)
        python3 infrastructure/operations/tests/test_rules.py
        s=Settings.test
        together test_configuration.py ComposeFiles PrivateFiles ${s}_refuses_secrets_that_protect_nothing \
            ${s}_refuses_settings_that_open_something \
            "${s}_new_settings_are_valid_and_private ${s}_a_second_init_keeps_everything ${s}_init_adds_only_what_is_missing \
            ${s}_refuses_an_open_folder_and_a_wrong_certificate ${s}_starting_checks_the_settings_first"
        ;;
    scenarios)
        start
        # The first visitor after a start is alone. The programs are still slow then.
        ./scripts/deploy-local.sh smoke
        s=Scenarios.test
        together test_scenarios.py \
            "${s}_01_restrictions ${s}_02_unsafe_starts ${s}_03_entrance ${s}_04_demo" \
            "${s}_05_payment ${s}_06_idempotency" \
            "${s}_07_fraud ${s}_08_refund ${s}_09_simulations ${s}_10_isolation" || { diagnose; exit 1; }
        # Each of these disturbs everything else.
        python3 "$tests/test_scenarios.py" ${s}_11_payment_service_is_killed \
            ${s}_12_docker_restarts_a_crashed_service ${s}_13_kafka_outage ${s}_14_redis_outage \
            ${s}_15_postgres_restart ${s}_16_restart_of_everything || { diagnose; exit 1; }
        ;;
    monitoring)
        start
        python3 "$tests/test_monitoring.py" Monitoring || { diagnose; exit 1; }
        ;;
    full-monitoring)
        start
        python3 "$tests/test_monitoring.py" FullMonitoring
        ;;
    browser)
        start
        cd frontend
        E2E_DEPLOYMENT_URL=$(sed -n 's/^PUBLIC_ORIGIN=//p' "$DEPLOY_HOME/settings.env") \
            npx playwright test --config playwright.backend.config.ts visitors simulations
        ;;
    registry) registry ;;
    releases)
        prepare
        registry
        # Only for this processor, unless the workflow asks for both.
        RELEASE_PLATFORMS=${RELEASE_PLATFORMS:-$(docker version --format '{{.Server.Os}}/{{.Server.Arch}}')} \
            ./scripts/release.sh build 0.1.0-test.1
        python3 "$tests/test_releases.py" || { diagnose; exit 1; }
        ;;
    delete)
        ./scripts/deploy-delete.sh payengine-deploy-test --yes
        if [ -e "$DEPLOY_HOME-restored/settings.env" ]; then
            DEPLOY_HOME=$DEPLOY_HOME-restored ./scripts/deploy-delete.sh payengine-restored-test --yes
        fi
        docker rm --force --volumes payengine-test-registry
        ;;
    *)
        sed -n '5,11p' "$0" | sed 's/^# \{0,1\}//'
        exit 1
        ;;
esac
