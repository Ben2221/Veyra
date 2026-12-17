#!/usr/bin/env python3
"""Validates the Kafka message contracts. Requires the jsonschema package.

Checks that every registered message has a valid schema and valid example, that
the example fits the shared envelope and carries its partition key, and that the
registry, the schema files, the topic list and the event catalogue agree.
"""
import json
import sys
from pathlib import Path

from jsonschema import Draft202012Validator, FormatChecker

ROOT = Path(__file__).resolve().parent.parent
MESSAGES = ROOT / "contracts" / "messages"
SERVICES = {
    "identity", "catalog", "cart", "inventory", "order",
    "payment", "fulfillment", "notification", "analytics",
}
SAMPLE_ID = "0197a1c0-0000-7000-8000-000000000000"

errors: list[str] = []


def load(path: Path):
    return json.loads(path.read_text(encoding="utf-8"))


def validate(label: str, schema: dict, instance: object) -> None:
    validator = Draft202012Validator(schema, format_checker=FormatChecker())
    for error in validator.iter_errors(instance):
        errors.append(f"{label}: {error.json_path}: {error.message}")


def compare(label: str, left: set, right: set) -> None:
    for item in sorted(left ^ right):
        errors.append(f"{label}: {item}")


envelope_schema = load(MESSAGES / "envelope.v1.schema.json")
Draft202012Validator.check_schema(envelope_schema)
messages = load(MESSAGES / "registry.json")["messages"]
catalogue = (ROOT / "docs" / "event-catalog.md").read_text(encoding="utf-8")
topic_lines = (ROOT / "infra" / "kafka" / "topics.txt").read_text(encoding="utf-8").splitlines()
declared = {line.split()[0] for line in topic_lines if line.strip() and not line.startswith("#")}
dead_letter_topics = {topic for topic in declared if topic.endswith(".dlt")}
topics = declared - dead_letter_topics

identities = [(m["type"], m["version"]) for m in messages]
if len(identities) != len(set(identities)):
    errors.append("registry: duplicate message type and version")

keys_by_topic: dict[str, set] = {}
for message in messages:
    name = f"{message['type']}.v{message['version']}"
    keys_by_topic.setdefault(message["topic"], set()).add(message["partitionKey"])
    compare(f"{name}: unknown service", {message["producer"], *message["consumers"]} - SERVICES, set())

    schema = load(MESSAGES / message["schema"])
    Draft202012Validator.check_schema(schema)
    if message["partitionKey"] not in schema["required"]:
        errors.append(f"{name}: partition key must be a required payload field")
    if not schema.get("examples"):
        errors.append(f"{name}: schema has no example")
    for example in schema.get("examples", []):
        validate(f"{name} payload", schema, example)
        validate(f"{name} envelope", envelope_schema, {
            "eventId": SAMPLE_ID,
            "eventType": message["type"],
            "eventVersion": message["version"],
            "aggregateId": SAMPLE_ID,
            "occurredAt": "2026-12-16T10:15:30Z",
            "correlationId": SAMPLE_ID,
            "causationId": None,
            "payload": example,
        })
    if f"`{message['type']}`" not in catalogue:
        errors.append(f"{name}: not documented in docs/event-catalog.md")

for topic, keys in keys_by_topic.items():
    if len(keys) != 1:
        errors.append(f"{topic}: messages disagree on the partition key {sorted(keys)}")

compare("topic missing from registry or topics.txt", set(keys_by_topic), topics)
# A consumer needs its dead letter topic only from the phase that implements it.
possible = {f"{m['topic']}.{consumer}.dlt" for m in messages for consumer in m["consumers"]}
compare("dead letter topic without a registered consumer", dead_letter_topics - possible, set())
compare(
    "schema missing from registry or disk",
    {m["schema"] for m in messages},
    {p.relative_to(MESSAGES).as_posix() for p in MESSAGES.glob("*/*.schema.json")},
)

if errors:
    print("\n".join(f"FAIL  {error}" for error in errors))
    sys.exit(1)
print(f"Validated {len(messages)} message contracts across {len(topics)} topics.")
