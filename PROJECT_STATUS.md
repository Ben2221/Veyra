# Project status

**Updated:** 2026-12-16
**Phase:** 2 of 8, identity and product catalogue
**State:** complete and verified in CI, awaiting the project owner's approval

Phase 1 was approved on 2026-12-16. Phase 3 does not start until Phase 2 is approved.

## What works

Through the gateway, a customer can register, sign in, stay signed in, change their name and password, and browse, filter and search products. An administrator can manage products, categories and roles, and look up customers.

## What was verified

GitHub Actions, on the `phase-2` branch. Nothing was compiled or run on the development machine, which has no Java, Maven or Docker.

| Check | Result |
|---|---|
| Unit and integration tests, against real PostgreSQL and Redis | 53 run, 0 failed, 0 skipped |
| Infrastructure checks on the running stack | All passed |
| API checks through the gateway on the running stack | All passed, including one trace across the gateway and Catalog |
| Image scans | No high or critical vulnerability that has a fix |
| Memory | 2.1 GB for the whole stack shortly after starting |

## Known gaps

- **No events yet.** Catalog does not publish `ProductCreated` or `ProductUpdated`. A reliable publisher needs the outbox, which the roadmap places in Phase 4.
- **No stock information** in the catalogue until Inventory exists.
- **Seed products have no images.** The API supports image links; the files come with the frontend.
- Test coverage and performance have not been measured.
- The production overlay has been validated but not started, and surviving a restart has not been tested.
- Rendering of the Mermaid diagrams has not been checked.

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

- The currency of a product is fixed when it is created.
- Registration does not verify the email address. Notification, which could send the message, arrives in Phase 6.
- Each order uses one currency. Seed data uses USD.
- Each order ships from one warehouse.
- A product has one or more variants, and each variant has its own SKU and price.
