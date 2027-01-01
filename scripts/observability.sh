#!/bin/sh
# Starts and stops the optional monitoring containers. They are a Compose project of their own, so
# PostgreSQL, Kafka and Redis are never touched. See docs/observability/overview.md.
set -eu
cd "$(dirname "$0")/.."

usage() {
    cat <<'TEXT'
Usage: ./scripts/observability.sh <command>

  start [monitoring|full]   monitoring: Prometheus, Alertmanager and Grafana (default)
                            full: also Tempo for traces, Loki and Alloy for logs
  stop                      stops the containers and keeps what they have stored
  status                    shows the containers and which services Prometheus reaches
  alerts                    shows the notifications of the last two days
  check                     validates all files and tests the alerting rules
TEXT
    exit 1
}

compose() {
    docker compose --env-file .env -f infrastructure/observability/compose.yml --profile full "$@"
}

case "${1:-}" in
    start)
        [ -e .env ] && grep -q '^GRAFANA_PASSWORD=' .env && grep -q '^METRICS_TOKEN=' .env || {
            echo "Run ./scripts/init-env.sh first. It adds the missing settings to .env." >&2
            exit 1
        }
        profile=${2:-monitoring}
        case "$profile" in monitoring | full) ;; *) usage ;; esac
        # Otherwise Docker would create the folder, and it would belong to another user.
        mkdir -p logs
        docker compose --env-file .env -f infrastructure/observability/compose.yml --profile "$profile" up -d --wait
        echo "Grafana: http://localhost:$(sed -n 's/^GRAFANA_PORT=//p' .env | tail -1 | grep . || echo 3000)" \
            "(the login is GRAFANA_USER and GRAFANA_PASSWORD in .env)"
        ;;
    stop) compose down ;;
    status)
        compose ps --format 'table {{.Service}}\t{{.Status}}'
        compose exec -T prometheus promtool query instant http://localhost:9090 'up{job="payengine"}'
        ;;
    alerts) compose logs --no-log-prefix alert-receiver ;;
    check)
        rules=/etc/prometheus
        # The example settings are enough for this, so it works without an .env file.
        export LOG_DIRECTORY="${TMPDIR:-/tmp}"
        run() {
            docker compose --progress quiet --env-file .env.example --project-name payengine-observability-check \
                -f infrastructure/observability/compose.yml --profile full run --rm --no-deps -T "$@"
        }
        work=$(mktemp -d)
        trap 'docker compose --env-file .env.example --project-name payengine-observability-check \
            -f infrastructure/observability/compose.yml --profile full down --volumes > /dev/null 2>&1; rm -r "$work"' EXIT
        # The first one also creates the network for all of them. The others do not depend on each other.
        run --entrypoint promtool prometheus check config "$rules/prometheus.yml"
        printf 'https://alerts.example/test' > "$work/alert-webhook-url"
        processes=
        together() {
            name=$1
            shift
            { "$@" > "$work/$name" 2>&1 || echo "$name" >> "$work/failed"; } &
            processes="$processes $!"
        }
        together rules run --entrypoint promtool -v "$PWD/infrastructure/observability/prometheus/tests:$rules/tests:ro" \
            prometheus test rules "$rules/tests/alerts.yml"
        together alerts run --entrypoint amtool alertmanager check-config /etc/alertmanager/alertmanager.yml
        together webhook run -v "$PWD/infrastructure/observability/alertmanager:/files:ro" \
            -v "$work/alert-webhook-url:/run/secrets/alert-webhook-url:ro" \
            --entrypoint amtool alertmanager check-config /files/alertmanager-webhook.yml
        together loki run loki -config.file=/etc/loki/loki.yml -verify-config -log.level=error
        together tempo run tempo -config.file=/etc/tempo/tempo.yml -config.verify=true
        together alloy run alloy validate /etc/alloy/config.alloy
        together definitions run -v "$PWD/infrastructure:/repo/infrastructure:ro" -v "$PWD/docs:/repo/docs:ro" \
            --entrypoint python alert-receiver /repo/infrastructure/observability/tests/check_definitions.py
        # shellcheck disable=SC2086
        wait $processes
        for name in rules alerts webhook loki tempo alloy definitions; do sed "s/^/$name: /" "$work/$name"; done
        [ ! -e "$work/failed" ] || { echo "Not valid: $(tr '\n' ' ' < "$work/failed")" >&2; exit 1; }
        echo "All files are valid"
        ;;
    *) usage ;;
esac
