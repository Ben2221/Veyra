#!/usr/bin/env python3
"""Validates real Kafka messages, given as a file of lines "topic|key|value".

Checks envelope, payload, topic and partition key against the registry, and that every
message type that the running services can send was seen. Dead letters are failures.
"""
import json
import sys
from collections import Counter
from pathlib import Path

from jsonschema import Draft202012Validator, FormatChecker

MESSAGES = Path(__file__).resolve().parent.parent / "contracts" / "messages"
# What verify-api.sh causes. Extend it together with that script.
EXPECTED = {
    "ReserveInventory", "ReleaseInventory", "InventoryReserved", "InventoryReservationFailed",
    "InventoryReleased", "StockLevelChanged", "OrderCreated", "OrderCancelled", "OrderFailed",
    "InitiatePayment", "CancelPayment", "RefundPayment", "PaymentInitiated", "PaymentSucceeded", "PaymentFailed",
    "RefundInitiated", "RefundCompleted", "CommitReservation", "InventoryCommitted", "OrderConfirmed",
    "FulfillmentRequested", "CancelFulfillment", "FulfillmentStarted", "FulfillmentCancelled", "ShipmentCreated",
    "ShipmentDelivered", "WarehouseUpdated", "ProductCreated",
}


def validator(path: Path) -> Draft202012Validator:
    return Draft202012Validator(json.loads(path.read_text(encoding="utf-8")), format_checker=FormatChecker())


envelope_validator = validator(MESSAGES / "envelope.v1.schema.json")
registry = {
    (m["type"], m["version"]): (m, validator(MESSAGES / m["schema"]))
    for m in json.loads((MESSAGES / "registry.json").read_text(encoding="utf-8"))["messages"]
}
errors: list[str] = []
seen: Counter = Counter()

for line in Path(sys.argv[1]).read_text(encoding="utf-8").splitlines():
    topic, key, value = line.split("|", 2)
    if topic.endswith(".dlt"):
        errors.append(f"{topic}: dead letter with key {key}")
        continue
    message = json.loads(value)
    problems = [error.message for error in envelope_validator.iter_errors(message)]
    entry = registry.get((message.get("eventType"), message.get("eventVersion")))
    if entry is None:
        problems.append("not in the registry")
    else:
        contract, payload_validator = entry
        seen[contract["type"]] += 1
        problems += [f"{error.json_path}: {error.message}" for error in payload_validator.iter_errors(message["payload"])]
        if contract["topic"] != topic:
            problems.append(f"belongs to {contract['topic']}")
        if str(message["payload"].get(contract["partitionKey"])) != key:
            problems.append(f"the key is not its {contract['partitionKey']}")
    errors += [f"{topic}: {message.get('eventType')}: {problem}" for problem in problems]

errors += [f"no {name} was sent" for name in sorted(EXPECTED - set(seen))]
if errors:
    print("\n".join(f"  FAIL  {error}" for error in errors))
    sys.exit(1)
for name, count in sorted(seen.items()):
    print(f"  ok    {name}: {count}")
print("All messages match their contracts.")
