#!/bin/sh
# Shows the events that a consumer could not process, or publishes one of them again. Fix the
# cause first; otherwise the event only comes back with a new offset.
#
#   ./scripts/replay-dead-letter.sh [consumer]             lists the dead letters
#   ./scripts/replay-dead-letter.sh [consumer] <offset>    publishes the dead letter with this offset
#
# The consumer is "notification", which is the default, "fraud", "reconciliation" for payment
# events, or "reconciliation-ledger" for ledger events.
#
# Every consumer receives a replayed event again. That is harmless, because consumers
# recognise an event by its ID. The dead letter itself stays in its topic until its retention
# ends.
set -eu
cd "$(dirname "$0")/.."

consumer=notification
events=payengine.payment.events.v1
case "${1:-}" in
    notification | fraud | reconciliation) consumer=$1; shift ;;
    reconciliation-ledger) consumer=reconciliation; events=payengine.ledger.events.v1; shift ;;
esac
case "${1:-}" in
    *[!0-9]*) echo "The offset must be a number." >&2; exit 2 ;;
esac

# The program for the container is passed as an argument, because it does not belong there.
docker compose exec -T kafka sh -euc '
export KAFKA_HEAP_OPTS="-Xms32m -Xmx128m"
bin=/opt/kafka/bin
broker=kafka:19092
events=$3
dead_letters=$events.$2.dlt
separator=$(printf "\t")

read_dead_letters() {
    "$bin/kafka-console-consumer.sh" --bootstrap-server "$broker" --topic "$dead_letters" --partition 0 \
        --timeout-ms 5000 "$@" 2>/dev/null
}

if [ -z "$1" ]; then
    read_dead_letters --offset earliest --formatter-property print.offset=true \
        --formatter-property print.headers=true --formatter-property print.value=false || true
    exit 0
fi

record=$(read_dead_letters --offset "$1" --max-messages 1 --formatter-property print.offset=true \
    --formatter-property print.key=true --formatter-property "key.separator=$separator") || true

# Kafka starts at another record if the offset does not exist.
case "$record" in
    "Offset:$1$separator"*) record=${record#*"$separator"} ;;
    *) echo "There is no dead letter with offset $1." >&2; exit 1 ;;
esac

# The console tools work with lines of text, and every valid event is a single line of JSON.
case "$record" in
    *"$separator{"*"}") ;;
    *) echo "This dead letter is not a JSON object, so it can never be processed." >&2; exit 1 ;;
esac
if [ "$(printf "%s\n" "$record" | wc -l)" -ne 1 ]; then
    echo "This dead letter has several lines and cannot be replayed with this script." >&2
    exit 1
fi

printf "%s\n" "$record" | "$bin/kafka-console-producer.sh" --bootstrap-server "$broker" --topic "$events" \
    --reader-property parse.key=true --reader-property "key.separator=$separator" \
    --command-property acks=all > /dev/null
echo "Published dead letter $1 to $events again."
' replay "${1:-}" "$consumer" "$events"
