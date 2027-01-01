#!/usr/bin/env bash
# Deletes a containerized deployment with ALL its data: customers, payments, ledger, events and monitoring.
# It is separate from deploy-local.sh, so that no routine command can do this. Without --yes it only shows
# what would be deleted.
#
#   ./scripts/deploy-delete.sh <name of the project> [--yes]
#
# DEPLOY_HOME chooses the deployment, as for deploy-local.sh. Settings, secrets and images remain.
set -euo pipefail
cd "$(dirname "$0")/.."

home=${DEPLOY_HOME:-$PWD/.deploy}
settings=$home/settings.env

fail() {
    echo "$*" >&2
    exit 1
}

[ $# -ge 1 ] || { sed -n '2,8p' "$0" | sed 's/^# \{0,1\}//'; exit 1; }
[ -e "$settings" ] || fail "There are no settings in $home"
project=$(sed -n 's/^DEPLOY_PROJECT=//p' "$settings" | tail -1)
[ "$1" = "$project" ] || fail "The project of $home is \"$project\", not \"$1\". Nothing was deleted"
# The environments that other scripts of this repository manage.
case "$project" in '' | payengine | payengine-observability | payengine-performance*)
    fail "\"$project\" is not a containerized deployment. Nothing was deleted" ;;
esac

# Docker's labels say who has created something, which a name cannot.
containers='' volumes='' networks=''
for one in "$project-monitoring" "$project"; do
    containers+=" $(docker ps --all --quiet --filter "label=com.docker.compose.project=$one" | tr '\n' ' ')"
    volumes+=" $(docker volume ls --quiet --filter "label=com.docker.compose.project=$one" | tr '\n' ' ')"
    networks+=" $(docker network ls --quiet --filter "label=com.docker.compose.project=$one" | tr '\n' ' ')"
done
for one in $containers; do
    files=$(docker inspect --format '{{index .Config.Labels "com.docker.compose.project.config_files"}}' "$one")
    case "$files" in
        *docker-compose.deploy.yml* | *infrastructure/deploy/monitoring.yml*) ;;
        *) fail "Container $one of this project was created with $files. Nothing was deleted" ;;
    esac
done

echo "Containers of $project:"
for one in $containers; do docker inspect --format '  {{.Name}} ({{.State.Status}})' "$one"; done
echo "Volumes, with all their data:"
for one in $volumes; do echo "  $one"; done
if [ "${2:-}" != --yes ]; then
    echo "Nothing was deleted. To delete all of this for good: $0 $project --yes"
    exit 0
fi

# "--volumes" means the empty volumes without a name that the images of Kafka and PostgreSQL create.
# shellcheck disable=SC2086
{
    [ -z "${containers// /}" ] || docker stop --time 60 $containers > /dev/null
    [ -z "${containers// /}" ] || docker rm --volumes $containers > /dev/null
    [ -z "${networks// /}" ] || docker network rm $networks > /dev/null
    [ -z "${volumes// /}" ] || docker volume rm $volumes > /dev/null
}
echo "Deleted. The settings and secrets are still in $home"
