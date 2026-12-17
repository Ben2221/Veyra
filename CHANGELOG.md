# Changelog

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

### Added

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
- Eleven architecture decision records. All are accepted except the payment provider.
- JSON Schema contracts for 32 Kafka messages, with a validation script.
- Docker Compose infrastructure: PostgreSQL, Redis (cache and cart), Kafka, Kafka UI, Prometheus, Grafana, Tempo and Mailpit.
- Separate development and production Compose overlays.
- Scripts to generate secrets, create databases and topics, and verify the running stack.
- GitHub Actions workflow that validates contracts and starts the infrastructure.
