# Project status

**Updated:** 2026-12-16
**Phase:** 1 of 8, architecture and foundation
**State:** complete and verified in CI, awaiting the project owner's approval

Phase 2 does not start until Phase 1 is approved.

## Phase 1 deliverables

| Deliverable | State |
|---|---|
| Architecture, service boundaries, data ownership | Written, awaiting review |
| Event contracts: 32 messages, 10 topics | Written and validated |
| Saga, order lifecycle, inventory concurrency design | Written, awaiting review |
| Docker Compose infrastructure | Started and verified in CI |
| Infrastructure verification script | 42 of 42 checks passed |
| CI workflow for the foundation | Passing |

## What was verified

[GitHub Actions run 49723590203](https://github.com/Ben2221/Veyra/actions/runs/49723590203) on 2026-12-16 started the development stack on a clean Linux machine:

- All containers became healthy, and the topic creation job completed.
- Each of the 8 database roles opens its own database and is refused by another service's database.
- The cache Redis evicts and the cart Redis does not.
- All 10 Kafka topics exist with the declared partitions, and a message was sent and received.
- Prometheus scrapes all 3 targets. Grafana reaches Prometheus and Tempo.
- All 32 message contracts are valid, the shell scripts pass linting, and both Compose configurations and the Prometheus configuration are valid.

## What was not verified

- The stack on the development machine, which has no Docker. Memory use has not been measured.
- The production overlay has been validated but not started.
- Data surviving a restart.
- A trace stored in Tempo. No service produces traces yet.
- That the Mermaid diagrams render.

Phase 2 needs Java, Maven and a Docker engine wherever the integration tests run, because they use Testcontainers. None of them is installed on the development machine.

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
