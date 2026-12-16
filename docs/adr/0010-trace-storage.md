# ADR 0010: Tempo for traces, without a collector

- **Status:** Accepted
- **Date:** 2026-12-16

## Context

OpenTelemetry defines how traces are produced and sent, not where they are stored. The brief requires tracing one order across services but names no trace storage.

## Decision

Add Grafana Tempo. Services send traces to it directly over OTLP. **Tempo is not in the brief's technology list**, but tracing cannot be shown without some storage.

## Alternatives

- **Jaeger:** equally capable, but a second user interface. Tempo is used within Grafana, next to the metrics.
- **An OpenTelemetry Collector in front:** useful for sampling and for switching vendors. It can be added later by changing one address, so it is left out for now.

## Consequences

- Metrics and traces are in one tool.
- Logs are structured JSON on standard output, without central storage. The correlation ID connects them. Phase 8 decides whether log storage is worth adding.
