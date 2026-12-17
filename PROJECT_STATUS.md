# Project status

**Updated:** 2026-12-17
**Phase:** 5 of 8, payments and distributed transactions
**State:** complete and verified in CI except for a real payment sandbox, which the project owner postponed. Awaiting the project owner's approval

Phase 1 was approved on 2026-12-16, Phases 2, 3, 4 and 5 on 2026-12-17. Phase 7 does not start until Phase 6 is approved.

**Nothing has ever been run against a real payment provider.** All payment results below come from the simulator in this repository.

## What works

Through the gateway, a customer can register, sign in, browse and search products, fill a cart at current prices, place an order, pay for it, follow its status and cancel it. Administrators manage products, categories, roles and orders. Administrators and warehouse managers manage stock.

New in Phase 5: an order whose stock is reserved gets a payment. Once it is paid, the stock is committed, the order is confirmed and the cart is emptied. If the customer cancels, does not pay in time, or the stock is lost, the saga closes or refunds the payment and returns the stock. Lost, repeated and forged webhooks do no harm, and nothing is decided while the provider does not answer. Operators can retry a stopped order, replay dead letters, and record a refund that was made by hand.

## What was verified

GitHub Actions, on the `phase-5` branch. Nothing was compiled or run on the development machine, which has no Java, Maven or Docker.

| Check | Result |
|---|---|
| Unit and integration tests, against real PostgreSQL, Redis and Kafka | 182 run, 0 failed, 0 skipped |
| The same webhook ten times | One payment event |
| Paying and cancelling at the same moment, 10 rounds each in Payment and in Order | One outcome every time |
| 100 buyers for 10 units, against real PostgreSQL | 10 succeeded, 90 were refused |
| Infrastructure checks on the running stack | All passed |
| API checks on the running stack | All passed, including a declined card, a paid order, its cancellation and refund, a lost webhook, and a cancellation while the provider did not answer |
| Messages sent by the running stack | All match their contracts; no dead letters |
| Image scans of the services | No high or critical vulnerability that has a fix. The simulator, a development tool, is not scanned |
| Memory | About 3.5 GiB for the whole stack shortly after starting |

## Known gaps

- **No real payment provider.** The brief requires a sandbox of Razorpay or Stripe. Until it exists, the Payment Service refuses to start in production, and the interface is only an assumption about how a real provider behaves.
- **The process ends at `CONFIRMED`.** Nothing is shipped before Phase 6. The refund of a delivered order is therefore tested only with a status set directly in the database.
- **Refunds cover the whole order.** Partial refunds are not possible.
- **No tool for parked outbox messages and failed webhooks.** They raise alerts, but need a correction in the database. Alerts are shown in Prometheus and sent nowhere.
- **Payments begun before the simulator restarts can never end,** because it keeps them in memory.
- **The migration of orders that were waiting for payment in Phase 4** has run only on empty databases.
- **Items added to a cart after checkout** are deleted together with the cart when the order is confirmed.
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

Made by the project owner on 2026-12-17:

- Only the payment simulator is built for now, without a test account at a provider ([ADR 0009](docs/adr/0009-payment-provider.md)).

Made during Phase 5, for review:

- The gateway sends `POST /payments/{id}/refund` to the Order Service ([ADR 0012](docs/adr/0012-admin-refund-through-the-order-service.md)).

Still open:

- **Stripe or Razorpay,** and when to add it.

## Assumptions

- The currency of a product is fixed when it is created.
- Registration does not verify the email address. Notification, which could send the message, arrives in Phase 6.
- Each order uses one currency. Seed data uses USD.
- Each order ships from one warehouse.
- A product has one or more variants, and each variant has its own SKU and price.
