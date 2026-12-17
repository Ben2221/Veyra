# Project status

**Updated:** 2026-12-17
**Phase:** 6 of 8, fulfillment and notifications
**State:** complete and verified in CI. Awaiting the project owner's approval

Phase 1 was approved on 2026-12-16, Phases 2, 3, 4 and 5 on 2026-12-17. Phase 7 does not start until Phase 6 is approved.

**Nothing has ever been run against a real payment provider.** All payment results below come from the simulator in this repository. Emails have only been sent to Mailpit, a development tool that keeps them.

## What works

Through the gateway, a customer can register, sign in, browse and search products, fill a cart at current prices, place an order, pay for it, follow it until it is delivered, and cancel it until it ships. Administrators manage products, categories, roles and orders. Administrators and warehouse managers manage stock.

New in Phase 6: a confirmed order goes to its warehouse, where staff pick, pack and ship it and confirm its delivery. A customer can cancel until it has shipped. If both happen at once, Fulfillment decides, and money and stock follow that decision. Administrators manage warehouses, and Inventory uses new ones and their workload when it allocates orders. Customers get emails about payment, confirmation, shipment, delivery, cancellation, failure and refund. Administrators get reports about revenue, orders, products, inventory and warehouses.

## What was verified

GitHub Actions, on the `phase-6` branch. Nothing was compiled or run on the development machine, which has no Java, Maven or Docker.

| Check | Result |
|---|---|
| Unit and integration tests, against real PostgreSQL, Redis and Kafka | 238 run, 0 failed, 0 skipped |
| Shipping and cancelling at the same moment, 30 rounds in Fulfillment and 10 in Order | One outcome every time |
| Every event of ten orders twice and in random order, in Analytics | The same report as in order |
| Mail server down | Ten attempts, then an alert; sent after an administrator's retry |
| The same webhook ten times | One payment event |
| Paying and cancelling at the same moment, 10 rounds each in Payment and in Order | One outcome every time |
| 100 buyers for 10 units, against real PostgreSQL | 10 succeeded, 90 were refused |
| Infrastructure checks on the running stack | All passed |
| API checks on the running stack | All passed, including payment, cancellation, refund, outages of Inventory and the provider, an order from checkout to delivery and refund, seven kinds of email in Mailpit, and all five reports |
| Messages sent by the running stack | All match their contracts; no dead letters |
| Image scans of the services | No high or critical vulnerability that has a fix. The simulator, a development tool, is not scanned |
| Memory | About 4.7 GiB for the whole stack shortly after starting |

## Known gaps

- **No real payment provider.** The brief requires a sandbox of Razorpay or Stripe. Until it exists, the Payment Service refuses to start in production, and the interface is only an assumption about how a real provider behaves.
- **No carrier is connected.** Staff enter the tracking number and confirm the delivery. Customers see the number but no stops on the way.
- **An order waits without a time limit in the warehouse.** Staff see the oldest first, but nothing raises an alert.
- **Warehouse managers can work in every warehouse.** They are not assigned to one.
- **Emails are plain text in English,** and could arrive twice if the service stops at the wrong moment. The production settings for a mail server have not been tried.
- **Analytics knows only what happened since it was started,** plus what Kafka still had, at most 7 days. A lost database can be restored only from a backup.
- **Reports cannot be exported.** They are JSON for the dashboard of Phase 7.
- **Refunds cover the whole order.** Partial refunds are not possible.
- **No tool for parked outbox messages and failed webhooks.** They raise alerts, but need a correction in the database. Alerts are shown in Prometheus and sent nowhere.
- **Payments begun before the simulator restarts can never end,** because it keeps them in memory.
- **Migrations of existing orders and products,** such as orders confirmed in Phase 5, have run only on empty databases.
- **Items added to a cart after checkout** are deleted together with the cart when the order is confirmed.
- **Catalogue availability ignores whether a warehouse is active,** because Catalog does not know it.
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

Made during Phase 6, for review:

- Analytics stores facts about each order instead of totals ([ADR 0013](docs/adr/0013-analytics-stores-facts.md)).
- Analytics is part of Phase 6, because the brief assigns it to no phase and the dashboard of Phase 7 needs it.

Made during Phase 5:

- The gateway sends `POST /payments/{id}/refund` to the Order Service ([ADR 0012](docs/adr/0012-admin-refund-through-the-order-service.md)).

Still open:

- **Stripe or Razorpay,** and when to add it.

## Assumptions

- The currency of a product is fixed when it is created.
- Registration does not verify the email address. Notification could send the message, but the brief does not ask for it.
- Each order uses one currency. Seed data uses USD.
- Each order ships from one warehouse.
- A product has one or more variants, and each variant has its own SKU and price.
