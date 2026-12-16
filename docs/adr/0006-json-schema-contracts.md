# ADR 0006: JSON Schema contracts in the repository

- **Status:** Proposed
- **Date:** 2026-12-16

## Context

Producers and consumers need versioned message contracts.

## Decision

Messages are JSON. Their JSON Schemas are in `contracts/messages` and checked in CI. Each service tests its messages against them as it is built. There is no schema registry.

## Alternatives

- **Avro with a schema registry:** smaller messages, and incompatible schemas are rejected when they are registered. It also adds a component that every producer and consumer depends on. With all services in one repository, CI can find the same errors earlier.

## Consequences

- Messages are readable in Kafka UI and in dead letter topics.
- Nothing blocks an invalid message at runtime except the consumer's own validation.
- If services move to separate repositories, this decision should be reconsidered.
