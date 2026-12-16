# ADR 0003: Polling transactional outbox

- **Status:** Accepted
- **Date:** 2026-12-16

## Context

A service must not change its state without announcing it, or announce a change that was rolled back. Kafka and PostgreSQL cannot share a transaction.

## Decision

Messages are inserted into an outbox table in the business transaction. A scheduled publisher in the same service sends them in order. An advisory lock allows one active publisher per service.

## Alternatives

- **Change data capture with Debezium:** lower delay and no polling, but it adds Kafka Connect and replication slots. A stalled slot can fill the database disk.
- **Several publishers using `SKIP LOCKED`:** faster, but two batches could send messages for the same order out of sequence.

## Consequences

- Delivery is at least once, so every consumer must deduplicate.
- Polling every 500 ms adds up to that much delay per saga step.
- One publisher limits each service's message rate. If that is reached, the outbox can be divided by partition key.
