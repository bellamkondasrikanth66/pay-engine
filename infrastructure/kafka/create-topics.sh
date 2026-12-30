#!/bin/sh
# Creates the event topics that are missing and applies the configured retention.
# It never deletes a topic or an event, so it is safe to repeat:
#   ./scripts/provision-kafka.sh
set -eu

# This runs next to the broker, so keep the command line tools small.
export KAFKA_HEAP_OPTS="-Xms32m -Xmx128m"
bin=/opt/kafka/bin
broker=kafka:19092

# create_topic <name> <partitions> <retention in ms>
create_topic() {
    "$bin/kafka-topics.sh" --bootstrap-server "$broker" --create --if-not-exists \
        --topic "$1" --partitions "$2" --replication-factor 1
    "$bin/kafka-configs.sh" --bootstrap-server "$broker" --alter --entity-type topics --entity-name "$1" \
        --add-config "retention.ms=$3,cleanup.policy=delete" > /dev/null
    echo "Topic '$1' is ready"
}

create_topic payengine.payment.events.v1 3 "$EVENT_RETENTION_MS"
create_topic payengine.ledger.events.v1 3 "$EVENT_RETENTION_MS"

# Events that one consumer could not process. Each consumer has its own topic, because the
# others may have processed the same event. One partition is enough for the few records
# expected here, and keeps them in the order in which they failed.
create_topic payengine.payment.events.v1.notification.dlt 1 "$DEAD_LETTER_RETENTION_MS"
create_topic payengine.payment.events.v1.fraud.dlt 1 "$DEAD_LETTER_RETENTION_MS"
create_topic payengine.payment.events.v1.reconciliation.dlt 1 "$DEAD_LETTER_RETENTION_MS"
create_topic payengine.ledger.events.v1.reconciliation.dlt 1 "$DEAD_LETTER_RETENTION_MS"
