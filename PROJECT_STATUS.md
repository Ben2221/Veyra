# Project status

**Updated:** 2026-12-17
**Phase:** 4 of 8, order management
**State:** complete and verified in CI, awaiting the project owner's approval

Phase 1 was approved on 2026-12-16, Phases 2 and 3 on 2026-12-17. Phase 5 does not start until Phase 4 is approved.

## What works

Through the gateway, a customer can register, sign in, browse and search products, see whether they are in stock, and fill a cart at current prices. Administrators manage products, categories and roles. Administrators and warehouse managers manage stock.

New in Phase 4: a customer can place an order from the cart, follow its status and cancel it. Repeating a request never creates a second order. The Order Service asks Inventory through Kafka to reserve the stock, and to release it after a cancellation. If Inventory is down, orders are accepted and completed when it returns. Administrators can search all orders and find those that need attention.

## What was verified

GitHub Actions, on the `phase-4` branch. Nothing was compiled or run on the development machine, which has no Java, Maven or Docker.

| Check | Result |
|---|---|
| Unit and integration tests, against real PostgreSQL, Redis and Kafka | 142 run, 0 failed, 0 skipped |
| 50 simultaneous requests with one idempotency key | 1 order |
| 100 buyers for 10 units, against real PostgreSQL | 10 succeeded, 90 were refused |
| Infrastructure checks on the running stack | All passed |
| API checks on the running stack | All passed, including an order placed while Inventory was stopped, and one trace from the gateway through Order, Inventory and back |
| Messages sent by the running stack | All match their contracts; no dead letters |
| Image scans | No high or critical vulnerability that has a fix |
| Memory | About 3 GiB for the whole stack shortly after starting |

## Known gaps

- **Orders cannot be paid.** Payment follows in Phase 5. Until then an order stops at `INVENTORY_RESERVED` and fails after 15 minutes, which returns its stock. No order reaches `CONFIRMED`, so the deletion of the cart is tested only with a simulated event.
- **No operator tools.** Dead letters, parked messages and orders that need attention raise alerts, but must be repaired by hand until Phase 5. The alerts are shown in Prometheus and sent nowhere.
- **Items added to a cart after checkout** will be deleted together with the cart when the order is confirmed.
- **Products created before Phase 4,** including the seed, were never announced to other services. Nothing consumes product events until Analytics in Phase 6.
- **Catalogue availability ignores whether a warehouse is active,** because Catalog does not know it.
- **Warehouses come only from the development seed** until Phase 6. A production database has none until then.
- **Inventory does not check that a SKU exists in Catalog,** so a typing error creates stock for an unknown SKU.
- **Seed products have no images.** The files come with the frontend.
- Test coverage and performance have not been measured.
- The production overlay has been validated but not started. Data surviving a restart of the whole stack has not been tested.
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
