# TODO

Each phase is verified and reviewed before the next one starts.

## Phase 1: Architecture and foundation

- [x] Architecture, service boundaries and database ownership
- [x] Message contracts with automated validation
- [x] Saga, order lifecycle and inventory concurrency design
- [x] Architecture decision records
- [x] Docker Compose infrastructure files
- [x] Infrastructure verification script and CI workflow
- [x] Start the stack and pass `scripts/verify-infra.sh` (in CI)
- [x] Run the CI workflow successfully
- [x] Decide the Spring Boot version: 4.1 with Java 25 (ADR 0011)
- [x] Review and approve Phase 1

## Phase 2: Identity and product catalogue

- [x] Maven parent, `platform-common`, and CI for compilation, tests, images and security scans
- [x] Identity: registration, login, refresh rotation, roles, audit log
- [x] API Gateway: routing, token checks, rate limits, correlation IDs
- [x] Catalog: products, variants, categories, search, Redis cache, seed data
- [x] OpenAPI documents, Dockerfiles, Compose entries and Prometheus targets for each service
- [x] Integration and security tests
- [x] Measure memory use
- [x] Review and approve Phase 2

## Phase 3: Cart and inventory

- [x] Cart with price validation and expiry
- [x] Stock, adjustments, transfers and movement ledger
- [x] Reservations, warehouse allocation and expiry
- [x] Test with 100 concurrent buyers and 10 units; record the results
- [x] Review and approve Phase 3

## Phase 4: Order management

- [x] Orders, state machine and status history
- [x] Idempotent order creation
- [x] Transactional outbox, consumer deduplication and dead letter topics
- [x] Publish `ProductCreated` and `ProductUpdated` from Catalog
- [x] Connect reservations to Kafka commands, and publish `StockLevelChanged`
- [x] Delete the cart when its order is confirmed
- [x] Reservation step of the saga
- [x] Catalogue availability from stock events
- [x] Review and approve Phase 4

## Phase 5: Payments and distributed transactions

- [x] Decide about the payment provider: simulator only for now (ADR 0009)
- [x] Payment provider interface and simulator
- [ ] Sandbox of a real provider, Stripe or Razorpay. Required by the brief, postponed by the project owner; needs a test account
- [x] Signed webhooks with deduplication
- [x] Saga with payment, compensation, deadlines and reconciliation
- [x] Design how an admin refund reaches the saga (ADR 0012)
- [x] Operator tools: retry a step, replay dead letters, record a refund made by hand
- [x] Review and approve Phase 5

## Phase 6: Fulfillment and notifications

- [x] Warehouses, picking, packing, shipping and tracking number
- [x] Update Inventory's warehouse copy from `WarehouseUpdated`
- [x] Send `FulfillmentRequested` for confirmed orders, and `CancelFulfillment` when one is cancelled
- [x] Cancellation race with shipment
- [x] Email notifications, with Mailpit in development
- [x] Analytics facts and reports (the brief's roadmap does not assign Analytics to a phase)
- [x] Review and approve Phase 6

## Phase 7: Frontend

- [x] Design system with light and dark themes
- [x] Product images for the seed data
- [x] Storefront
- [x] Admin dashboard
- [x] Component and end-to-end tests
- [x] Frontend served by Nginx in Compose, with a Content-Security-Policy
- [x] Gateway trusts `X-Real-IP` from Nginx only
- [ ] Review and approve Phase 7

## Phase 8: Production engineering

- [ ] Order trace across at least three services
- [ ] Grafana dashboards and alerts, including consumer lag for stopped consumers
- [ ] Load and security tests
- [ ] TLS in front of Nginx, `Strict-Transport-Security`, Kafka authentication, separate migration roles
- [ ] Cloud deployment guide and backup restore exercise
