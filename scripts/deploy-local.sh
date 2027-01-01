#!/usr/bin/env bash
# Runs the whole of PayEngine in containers on this computer. See docs/deployment/quick-start.md.
# It never touches the development environment, which has other settings, volumes and ports.
#
#   init                        creates the settings, secrets and certificate that are missing
#   check                       validates all of them, and the Compose files
#   build                       builds the images
#   start [monitoring|full]     starts everything, by default without monitoring
#   status                      shows the containers and the addresses
#   logs [service] [options]    shows the output, for example: logs payment-service --follow
#   stats                       shows memory and processor use
#   restart <service>           restarts one container
#   verify                      checks that everything works and nothing else is reachable
#   smoke                       uses the demo like a visitor, which leaves records for about an hour
#   stop                        stops everything and keeps all data
#   compose <arguments>         runs any other Docker Compose command for this deployment
#
# DEPLOY_HOME chooses another folder for the settings, and so another deployment. Deleting data is a
# script of its own: ./scripts/deploy-delete.sh
set -euo pipefail
cd "$(dirname "$0")/.."

home=${DEPLOY_HOME:-$PWD/.deploy}
# An installed release lies in <home>/releases/<version>/files.
[ -n "${DEPLOY_HOME:-}" ] || [ ! -e ../release.json ] || home=$(cd ../../.. && pwd)
case "$home" in /*) ;; *) home=$PWD/$home ;; esac
settings=$home/settings.env
compose_files=(docker-compose.deploy.yml)
# ./scripts/release.sh installs each release in a folder of its own, with this script and the images next to it.
images=$PWD/../images.env
[ -e "$images" ] && compose_files+=(docker-compose.server.yml) || images=
monitoring_files=(infrastructure/observability/compose.yml infrastructure/deploy/monitoring.yml)

fail() {
    echo "$*" >&2
    exit 1
}

setting() {
    sed -n "s/^$1=//p" "$settings" | tail -1
}

# The names of all secrets come from the Compose files, so there is only one list of them.
secret_names() {
    cat "${compose_files[@]}" "${monitoring_files[@]}" | sed -nE 's#.*\$\{DEPLOY_HOME:\?\}/secrets/([A-Z_]+).*#\1#p' | sort -u
}

# Variables of the shell would win over the settings, and could come from development. So Docker gets
# only what it needs to work. Without the records about a build, which contain the time, building the same
# files again gives the same image.
clean() {
    local variables=("PATH=$PATH" "HOME=$HOME" "DEPLOY_HOME=$home" BUILDX_NO_DEFAULT_ATTESTATIONS=1) name
    for name in DOCKER_HOST DOCKER_CONTEXT DOCKER_CONFIG DOCKER_DEFAULT_PLATFORM XDG_RUNTIME_DIR TMPDIR TERM COMPOSE_PARALLEL_LIMIT SERVICE_PROFILE; do
        [ -z "${!name:-}" ] || variables+=("$name=${!name}")
    done
    env -i "${variables[@]}" "$@"
}

compose() {
    if [ -n "$images" ]; then
        clean docker compose --env-file "$settings" --env-file "$images" -f "${compose_files[0]}" -f "${compose_files[1]}" "$@"
    else
        clean docker compose --env-file "$settings" -f "${compose_files[0]}" "$@"
    fi
}

monitoring() {
    local config=alertmanager.yml
    [ "$(setting ALERT_DELIVERY)" != webhook ] || config=alertmanager-webhook.yml
    clean env OBSERVABILITY_PROJECT="$(setting DEPLOY_PROJECT)-monitoring" LOG_DIRECTORY=deployment-logs \
        ALERTMANAGER_CONFIG="$config" \
        GRAFANA_PASSWORD=unused METRICS_TOKEN=unused \
        PROMETHEUS_TARGETS="$PWD/infrastructure/deploy/prometheus-targets.yml" \
        docker compose --env-file "$settings" -f "${monitoring_files[0]}" -f "${monitoring_files[1]}" "$@"
}

init() {
    umask 077
    mkdir -p "$home/secrets" "$home/tls"
    chmod 700 "$home"
    if [ ! -e "$settings" ]; then
        # A release is meant for a small server, which other people use as well.
        sed "${images:+s/^DEMO_MAX_ACTIVE=.*/DEMO_MAX_ACTIVE=5/; s/^SIMULATION_MAX_RUNNING=.*/SIMULATION_MAX_RUNNING=2/}" \
            .env.deploy.example > "$settings"
        echo "Created the settings in $settings"
    fi
    local name created=0
    # A newer version may need another setting. Existing ones are never changed.
    while IFS= read -r name; do
        grep -q "^${name%%=*}=" "$settings" && continue
        echo "$name" >> "$settings"
        echo "Added the new setting $name"
    done < <(grep '^[A-Z_]*=' .env.deploy.example)
    for name in $(secret_names); do
        [ -e "$home/secrets/$name" ] && continue
        openssl rand -hex 24 | tr -d '\n' > "$home/secrets/$name"
        created=$((created + 1))
    done
    echo "Created $created missing secrets"
    create_certificate
    # Programs in containers have other users, who must be able to read the files. On this computer,
    # the folder above them keeps everybody else out.
    chmod 755 "$home/secrets" "$home/tls"
    find "$home/secrets" "$home/tls" -type f -exec chmod 444 {} +
}

origin_host() {
    setting PUBLIC_ORIGIN | sed -E 's#^https://##; s#:[0-9]+$##'
}

create_certificate() {
    [ -e "$home/tls/certificate.pem" ] && [ -e "$home/tls/key.pem" ] && return
    local config=$home/tls/request.conf host
    host=$(origin_host)
    cat > "$config" <<CONFIG
[req]
distinguished_name = name
x509_extensions = extensions
prompt = no
[name]
CN = $host
O = PayEngine local deployment
[extensions]
basicConstraints = critical, CA:FALSE
keyUsage = critical, digitalSignature
extendedKeyUsage = serverAuth
subjectAltName = DNS:$host, DNS:localhost, IP:127.0.0.1
CONFIG
    openssl ecparam -name prime256v1 -genkey -noout -out "$home/tls/key.pem"
    openssl req -x509 -new -sha256 -days 397 -key "$home/tls/key.pem" -out "$home/tls/certificate.pem" -config "$config"
    rm "$config"
    echo "Created a certificate for $host that only this deployment uses. Browsers will warn about it"
}

check() {
    [ -e "$settings" ] || fail "There are no settings. Run ./scripts/deploy-local.sh init"
    local problems=() name value seen=''

    case "$(ls -ld "$home")" in drwx------*) ;; *) problems+=("Other users can open $home. Run: chmod 700 '$home'") ;; esac

    # A line that does nothing would suggest a protection or a change that does not exist.
    while IFS= read -r name; do
        # After a return to an older release, those of the newer one may remain.
        grep -q "^$name=" .env.deploy.example ${NEWER_SETTINGS:+"$NEWER_SETTINGS"} || problems+=("$name is not a setting of this deployment. See .env.deploy.example")
    done < <(sed -nE 's/^[[:space:]]*(export[[:space:]]+)?([A-Za-z_][A-Za-z0-9_]*)=.*/\2/p' "$settings")
    while IFS= read -r name; do
        [ "$name" = LOG_FORMAT ] || [ -n "$(setting "$name")" ] || problems+=("$name is missing or empty. \"init\" adds missing settings")
    done < <(sed -n 's/^\([A-Z_]*\)=.*/\1/p' .env.deploy.example)

    [[ $(setting DEPLOY_PROJECT) =~ ^[a-z0-9][a-z0-9_-]*$ ]] || problems+=("DEPLOY_PROJECT may contain only small letters, digits, - and _")
    case "$(setting DEPLOY_PROJECT)" in payengine | payengine-observability | payengine-performance*)
        problems+=("DEPLOY_PROJECT must not be the name of another environment of this repository") ;;
    esac
    [[ $(setting PUBLIC_ORIGIN) =~ ^https://[A-Za-z0-9.-]+(:[0-9]+)?$ ]] ||
        problems+=("PUBLIC_ORIGIN must be one address with https:// and without a path, because sessions need HTTPS")
    [ "$(setting WEB_ADDRESS)" = 127.0.0.1 ] ||
        problems+=("WEB_ADDRESS must be 127.0.0.1. This deployment is not prepared for the internet yet")
    [[ $(setting EDGE_SUBNET) =~ ^(10|172\.(1[6-9]|2[0-9]|3[01])|192\.168)\.[0-9.]+/(2[4-9])$ ]] ||
        problems+=("EDGE_SUBNET must be a small private network such as 172.31.83.0/28, because the gateway trusts it")
    case "$(setting FRONT_PROXY)" in none | host) ;; *) problems+=("FRONT_PROXY must be none or host") ;; esac
    [[ $(setting PUBLIC_SUBNET) =~ ^(10|172\.(1[6-9]|2[0-9]|3[01])|192\.168)\.[0-9.]+/28$ ]] && [ "$(setting PUBLIC_SUBNET)" != "$(setting EDGE_SUBNET)" ] ||
        problems+=("PUBLIC_SUBNET must be a private network such as 172.31.83.16/28, and another one than EDGE_SUBNET")

    for name in DISK_WARNING_PERCENT DISK_CRITICAL_PERCENT BACKUP_KEEP BACKUP_RESERVE_MB MAX_CONCURRENT_REQUESTS \
        MAX_CONCURRENT_RESERVED MAX_CONCURRENT_PER_VISITOR; do
        [[ $(setting "$name") =~ ^[0-9]{1,6}$ ]] || problems+=("$name must be a whole number")
    done
    case "$(setting ALERT_DELIVERY)" in
        local) ;;
        webhook)
            # Without encryption only to another container, whose name has no point.
            grep -qsxE 'https://[^[:space:]]+|http://[a-z0-9-]+(:[0-9]+)?(/[^[:space:]]*)?' "$home/alert-webhook-url" ||
                problems+=("$home/alert-webhook-url must contain one address with https://, because ALERT_DELIVERY is webhook")
            ;;
        *) problems+=("ALERT_DELIVERY must be local or webhook") ;;
    esac

    for name in $(secret_names); do
        if [ ! -s "$home/secrets/$name" ]; then
            problems+=("The secret $name is missing or empty")
            continue
        fi
        value=$(cat "$home/secrets/$name")
        if ! [[ $value =~ ^[A-Za-z0-9._~+/=-]{32,}$ ]] || [ "$(printf %s "$value" | fold -w 1 | sort -u | wc -l)" -lt 8 ]; then
            problems+=("The secret $name is not a random value of at least 32 characters")
        elif [[ $seen == *"|$value|"* ]]; then
            problems+=("The secret $name has the same value as another one")
        elif [ -e .env ] && grep -qF -- "$value" .env; then
            problems+=("The secret $name is also used in development")
        fi
        seen="$seen|$value|"
    done

    if ! openssl x509 -in "$home/tls/certificate.pem" -noout -checkend 86400 > /dev/null 2>&1; then
        problems+=("The certificate is missing, or it expires within a day. Delete $home/tls/*.pem and run init again")
    elif [ "$(openssl x509 -in "$home/tls/certificate.pem" -noout -pubkey)" != "$(openssl pkey -in "$home/tls/key.pem" -pubout 2> /dev/null)" ]; then
        problems+=("The certificate and its key do not belong together")
    elif ! grep -qF "DNS:$(origin_host)" <<< "$(openssl x509 -in "$home/tls/certificate.pem" -noout -text)"; then
        problems+=("The certificate is not for $(origin_host). Delete $home/tls/*.pem and run init again")
    fi

    if [ ${#problems[@]} -gt 0 ]; then
        printf 'Problem: %s\n' "${problems[@]}" >&2
        fail "Nothing was started"
    fi
    write_front_proxy
    mkdir -p "$home/status"
    chmod 755 "$home/status"
    [ -e "$home/alert-webhook-url" ] || : > "$home/alert-webhook-url"
    chmod 444 "$home/alert-webhook-url"
    compose config --quiet
    monitoring --profile full config --quiet
    echo "The settings are valid"
}

# Docker passes connections of this computer on from the first address of the network "public".
write_front_proxy() {
    [ -n "$images" ] || return 0
    local subnet file=$home/front-proxy.conf
    subnet=$(setting PUBLIC_SUBNET)
    subnet=${subnet%/*}
    {
        echo "# Written by deploy-local.sh from the setting FRONT_PROXY"
        if [ "$(setting FRONT_PROXY)" = host ]; then
            echo "set_real_ip_from ${subnet%.*}.$((${subnet##*.} + 1));"
            echo "real_ip_header X-Forwarded-For;"
        fi
    } > "$file.new"
    chmod 644 "$file.new"
    # An unchanged file keeps its place, because a container sees the file and not its name.
    if cmp -s "$file.new" "$file"; then rm "$file.new"; else mv "$file.new" "$file"; fi
}

# Nginx reads these files only when it starts, and Compose does not notice that a renewed one has the same name.
renew_web() {
    if compose exec -T web cat /run/secrets/tls-certificate | cmp -s - "$home/tls/certificate.pem" &&
        { [ -z "$images" ] || compose exec -T web cat /etc/nginx/front-proxy.conf | cmp -s - "$home/front-proxy.conf"; }; then
        return 0
    fi
    echo "Starting web again with the new certificate or proxy"
    compose up --detach --no-deps --force-recreate --wait --wait-timeout 60 web
}

start() {
    [ ! -e "$home/restore-in-progress" ] ||
        fail "A backup was not restored completely. Repeat ./scripts/backup.sh restore, or delete this deployment"
    check
    case "${1:-core}" in core | monitoring | full) ;; *) fail "Choose monitoring or full, or nothing" ;; esac
    # Only with full monitoring does anybody collect traces and log files.
    export SERVICE_PROFILE=
    [ "${1:-}" = full ] && SERVICE_PROFILE=observability
    if ! compose up --detach --wait --wait-timeout 420; then
        compose ps --all --format 'table {{.Service}}\t{{.Status}}' >&2
        fail "Not everything has started. Look at ./scripts/deploy-local.sh logs <service>"
    fi
    renew_web
    if [ "${1:-core}" != core ]; then
        DEPLOY_HOME=$home python3 infrastructure/operations/backup.py publish
        monitoring --profile "$1" up --detach --wait --wait-timeout 180
    fi
    addresses
}

addresses() {
    echo "PayEngine: $(setting PUBLIC_ORIGIN)"
    if [ -n "$(monitoring --profile full ps --quiet grafana 2> /dev/null)" ]; then
        echo "Grafana: http://localhost:$(setting GRAFANA_PORT), user $(setting GRAFANA_USER), password in $home/secrets/GRAFANA_PASSWORD"
        echo "Prometheus: http://localhost:$(setting PROMETHEUS_PORT), Alertmanager: http://localhost:$(setting ALERTMANAGER_PORT)"
    fi
}

project_containers() {
    docker ps --quiet --filter "label=com.docker.compose.project=$(setting DEPLOY_PROJECT)"
    docker ps --quiet --filter "label=com.docker.compose.project=$(setting DEPLOY_PROJECT)-monitoring"
}

command=${1:-}
# The release that is deployed decides about its containers, whichever version this script has.
if [ -z "$images" ] && [ -e "$home/releases/current" ]; then
    version=$(cat "$home/releases/current")
    [[ $version =~ ^[0-9A-Za-z.-]+$ ]] || fail "$home/releases/current does not contain a version"
    case "$command" in
        init) ;;
        build) fail "This deployment uses release $version. ./scripts/release.sh deploys another one" ;;
        *) exec env DEPLOY_HOME="$home" "$home/releases/$version/files/scripts/deploy-local.sh" "$@" ;;
    esac
fi
[ $# -eq 0 ] || shift
case "$command" in
    init | check | start) "$command" "$@" ;;
    build)
        [ -z "$images" ] || fail "A release is never built where it runs"
        check
        compose build "$@"
        ;;
    status)
        compose ps --all --format 'table {{.Service}}\t{{.Status}}\t{{.Ports}}'
        monitoring --profile full ps --format 'table {{.Service}}\t{{.Status}}\t{{.Ports}}'
        addresses
        ;;
    logs) compose logs --tail 200 "$@" ;;
    stats)
        containers=$(project_containers)
        [ -n "$containers" ] || fail "Nothing is running"
        # shellcheck disable=SC2086
        docker stats --no-stream --format 'table {{.Name}}\t{{.MemUsage}}\t{{.MemPerc}}\t{{.CPUPerc}}\t{{.PIDs}}' $containers
        ;;
    restart)
        [ $# -eq 1 ] || fail "Which service? For example: restart payment-service"
        compose restart "$1"
        compose up --detach --no-deps --no-recreate --wait "$1"
        ;;
    verify) DEPLOY_HOME=$home exec python3 infrastructure/deploy/tests/verify.py ;;
    smoke) DEPLOY_HOME=$home exec python3 infrastructure/deploy/tests/smoke.py ;;
    stop)
        monitoring --profile full stop
        compose stop
        echo "Everything is stopped. All data is kept"
        ;;
    compose) compose "$@" ;;
    monitoring) monitoring --profile full "$@" ;;
    *)
        sed -n '5,20p' "$0" | sed 's/^# \{0,1\}//'
        exit 1
        ;;
esac
