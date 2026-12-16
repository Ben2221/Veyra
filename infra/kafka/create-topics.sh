#!/usr/bin/env bash
# Creates every topic declared in topics.txt. Safe to run repeatedly. It does
# not alter existing topics: changing the partition count of a keyed topic
# remaps keys and breaks ordering, so that needs a planned migration.
set -euo pipefail

topics_file="$(dirname "$0")/topics.txt"

# The list is read on fd 3 so that the Kafka CLI cannot consume it from stdin.
while read -r name partitions retention_ms <&3; do
  [[ -z "$name" || "$name" == \#* ]] && continue
  /opt/kafka/bin/kafka-topics.sh \
    --bootstrap-server "$BOOTSTRAP_SERVER" \
    --create --if-not-exists \
    --topic "$name" \
    --partitions "$partitions" \
    --replication-factor "$REPLICATION_FACTOR" \
    --config "retention.ms=$retention_ms"
done 3< "$topics_file"

echo "All declared topics exist."
