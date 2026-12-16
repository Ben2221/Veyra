# Project status

**Updated:** 2026-12-16
**Phase:** 1 of 8, architecture and foundation
**State:** files complete; **not finished**, because the containers have never been started

Phase 2 does not start until the stack has been verified and Phase 1 is approved.

## Phase 1 deliverables

| Deliverable | State |
|---|---|
| Architecture, service boundaries, data ownership | Written, awaiting review |
| Event contracts: 32 messages, 10 topics | Written and validated |
| Saga, order lifecycle, inventory concurrency design | Written, awaiting review |
| Docker Compose infrastructure | Written, **never run** |
| Infrastructure verification script | Written, tested only against fake commands |
| CI workflow for the foundation | Written, **never run** |

## What was verified

Checked on 2026-12-16 without Docker:

- All 32 message schemas and examples are valid, and agree with the topic list and the event catalogue.
- The three Compose files are valid against the official Compose schema. All variables, volumes, networks, mounts and dependencies resolve.
- All eight image tags exist in their registries, and their users, entrypoints and volumes match the configuration.
- All shell scripts parse. `init-env.sh` creates 12 different secrets and does not overwrite an existing `.env`.
- The remaining scripts behave correctly against fake `docker`, `curl`, `psql` and Kafka commands, including reporting a simulated isolation failure.
- Documentation links and anchors resolve.

## What was not verified

Docker is not installed on the development machine, and the project owner chose not to install it during Phase 1. These points are therefore unproven:

- That any container starts or becomes healthy.
- That the database roles, Redis policies, Kafka topics and Grafana data sources work in practice.
- Actual memory use.
- The GitHub Actions workflow.
- That the Mermaid diagrams render. They have only been read through.

### How to close the gap

Either of these is enough:

1. Push the repository to GitHub. `foundation.yml` starts the stack on a GitHub runner and verifies it. No local installation is needed.
2. Run the [quick start](README.md#quick-start) on a machine with Docker.

Docker becomes unavoidable in Phase 2, because the integration tests use Testcontainers. Java and Maven are not installed yet either.

## Decisions

Made by the project owner on 2026-12-16:

- Spring Boot 4.1 with Java 25 instead of 3.x ([ADR 0011](docs/adr/0011-spring-boot-version.md)).
- The warehouse is chosen by Inventory, not Fulfillment ([ADR 0005](docs/adr/0005-allocate-warehouse-at-reservation.md)).
- The saga has an additional stock commit step after payment ([saga](docs/saga-pattern.md#the-added-commit-step)).
- Tempo is added to store traces ([ADR 0010](docs/adr/0010-trace-storage.md)).
- The added messages and endpoints, marked † in the [event](docs/event-catalog.md) and [API](docs/api-design.md) documents, are accepted.
- The stack is verified by the GitHub Actions workflow, not on the development machine.

Still open:

- **Stripe or Razorpay.** Stripe is proposed ([ADR 0009](docs/adr/0009-payment-provider.md)). Needed before Phase 5.

## Assumptions

- Each order uses one currency. Seed data uses USD.
- Each order ships from one warehouse.
- A product has one or more variants, and each variant has its own SKU and price.
