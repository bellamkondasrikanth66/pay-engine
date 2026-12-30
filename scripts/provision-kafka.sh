#!/bin/sh
# Starts Kafka and creates any event topic that is missing. Keeps existing events.
set -eu
cd "$(dirname "$0")/.."

./scripts/init-env.sh
docker compose up -d --wait kafka
docker compose exec -T kafka /bin/sh /opt/payengine/create-topics.sh
