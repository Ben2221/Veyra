#!/usr/bin/env bash
# Checks every message in the running stack against its contract, and that nothing failed.
# Run it after verify-api.sh, which causes messages. Requires the Python package jsonschema.
set -euo pipefail
cd "$(dirname "$0")/.."

# read_topic <name>: one line per message, with its key
read_topic() {
  docker compose exec -T -e KAFKA_HEAP_OPTS=-Xmx128m kafka /opt/kafka/bin/kafka-console-consumer.sh \
    --bootstrap-server localhost:9092 --topic "$1" --from-beginning --timeout-ms 8000 \
    --formatter-property print.key=true --formatter-property key.separator='|' < /dev/null 2> /dev/null || true
}

messages="$(mktemp)"
trap 'rm -f "$messages"' EXIT
while read -r name _ <&3; do
  [[ -z "$name" || "$name" == \#* ]] && continue
  read_topic "$name" | sed "s/^/$name|/" >> "$messages"
done 3< infra/kafka/topics.txt

python3 scripts/validate_messages.py "$messages"
