# Changelog

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

### Added

- Frontend: one React and TypeScript application with a storefront (catalogue, search, filters, product pages, cart, checkout, simulated payment, order history and tracking, profile) and an admin area (overview, analytics, products, categories, orders, fulfillment, inventory, warehouses, customers, payments, refunds and emails), in light and dark themes.
- The frontend is served by Nginx in Compose on http://localhost:8000, with a Content-Security-Policy, and forwards `/api` to the gateway.
- The gateway takes the client's address from `X-Real-IP` when the connection comes from a trusted proxy (`veyra.gateway.trusted-proxies`).
- Pictures for the sample products.
- Component tests with Vitest and React Testing Library, and Playwright tests of an order from registration to delivery on the running stack.
- A frontend workflow in CI, and a scan of the frontend image.
- Fulfillment Service: warehouses, picking, packing, shipments with tracking number, and delivery.
- Orders continue to `PROCESSING`, `SHIPPED` and `DELIVERED`, and show their carrier and tracking number.
- Inventory takes shipped goods out of stock and follows the warehouses and workload of Fulfillment.
- Notification Service: emails about payment, confirmation, shipment, delivery, cancellation, failure and refund, with retries, an alert and a tool to send a failed one again.
- Analytics Service: reports about revenue, orders, products, inventory and fulfillment.
- Catalog announces products that other services never heard of.
- Payment Service: payments, refunds, signed and deduplicated webhooks, and regular reconciliation with the provider.
- Payment simulator for development and tests, which can decline, lose or repeat webhooks, and reject refunds.
- The saga confirms paid orders, and refunds them if they are cancelled or their stock is lost.
- Refund of a delivered order by an administrator.
- Operator tools: retry the current step of an order, list and replay dead letters, and record a refund that was made by hand.
- Alerts for a payment provider that does not answer and for webhooks that cannot be processed.
- Order Service: idempotent checkout, status history, cancellation, and a saga that reserves and releases stock with deadlines and retries.
- Messaging library: transactional outbox, consumer deduplication, retries and dead letter topics, with traces and correlation IDs that continue through Kafka.
- Inventory carries out reservation commands from Kafka and announces every stock level.
- Catalog publishes product events and shows availability; the cart repeats it.
- The cart is deleted when its order is confirmed.
- Alerts for delayed or parked messages, dead letters and orders that need attention.
- A check of every message in the running stack against its contract.
- Cart Service: carts in Redis with price validation, limits and expiry after 30 days.
- Inventory Service: stock, adjustments, transfers, movement ledger, and reservations with warehouse allocation and expiry.
- Concurrency tests, including 100 buyers for 10 units.
- Internal price lookup in Catalog.
- `503` instead of `500` when PostgreSQL or Redis is unavailable.
- Identity Service: registration, login, rotating refresh tokens with reuse detection, account lockout, roles and audit log.
- Catalog Service: products with variants, categories, full-text search, Redis cache, audit log and sample data.
- API Gateway: routing, token checks, rate limits, correlation IDs and uniform errors.
- Integration tests with Testcontainers, vulnerability scans of every image, and an API check on the running stack.
- Architecture, database, API, event, saga, inventory, security, deployment and testing documentation.
- Thirteen architecture decision records.
- JSON Schema contracts for 32 Kafka messages, with a validation script.
- Docker Compose infrastructure: PostgreSQL, Redis (cache and cart), Kafka, Kafka UI, Prometheus, Grafana, Tempo and Mailpit.
- Separate development and production Compose overlays.
- Scripts to generate secrets, create databases and topics, and verify the running stack.
- GitHub Actions workflow that validates contracts and starts the infrastructure.

### Changed

- Cancelling a confirmed order asks Fulfillment first whether it has shipped. Until then the order is `CANCELLATION_PENDING` instead of `REFUND_PENDING`.
- `PaymentFailed`, `RefundFailed` and `FulfillmentCancelled` are consumed only by the Order Service.
- Kafka messages without `occurredAt` are rejected, as their contract always demanded.
- Cancelling an order closes its payment before its stock is released.
- CI and image builds download from a mirror of Maven Central, which refused too many requests.
