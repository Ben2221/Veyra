# ADR 0002: Orchestrated saga over Kafka

- **Status:** Proposed
- **Date:** 2026-12-16

## Context

An order spans stock, payment and fulfillment. Either each service reacts to the others' events (choreography), or one service directs the process (orchestration).

## Decision

The Order Service orchestrates. It sends commands through Kafka, stores progress in its own database and applies deadlines.

## Alternatives

- **Choreography:** less coupling to one service, but the process is not written down anywhere in the code. With this many compensation paths, "why is this order stuck?" becomes hard to answer.
- **Orchestration over HTTP:** simpler to follow, but an unavailable service fails the order immediately, and a timeout leaves the result unknown.
- **A workflow engine such as Temporal:** strong in production, but it would hide the mechanisms this project exists to demonstrate.

## Consequences

- The whole process can be read in one place and tested as a state machine.
- The Order Service knows the commands of three others. That coupling is limited to the message contracts.
- Checkout is asynchronous, so the client must poll for the result.
