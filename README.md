# Veyra

**Commerce, orchestrated.**

Veyra is a distributed commerce and order management platform. It coordinates product catalogues, carts, inventory, payments, warehouses and fulfillment through independently deployable services.

Its focus is the hard part of commerce: an order involves stock, money and goods held by different systems that cannot share a transaction. Veyra is designed so that stock is never oversold, a retry never charges twice, and an interrupted order always reaches a known state.

> **Status: Phase 7 of 8, frontend.** Customers shop, pay, cancel and follow their parcel in a web storefront, and get an email about every step. Staff run the catalogue, orders, warehouses, stock, payments and refunds in an admin area with reports. Payments go to a simulated provider, and no carrier is connected. [PROJECT_STATUS.md](PROJECT_STATUS.md) lists what has and has not been verified.

## Architecture

```mermaid
flowchart LR
    Web["Storefront and admin"] --> GW["API Gateway"]
    GW --> Svc["Identity, Catalog, Cart, Inventory,<br/>Order, Payment, Fulfillment, Analytics"]
    Svc --> DB[("One database<br/>per service")]
    Svc <-.-> K{{"Kafka"}}
    K -.-> N["Notification"]
```

| Problem | Approach | Details |
|---|---|---|
| Overselling | One conditional `UPDATE`, backed by check constraints | [Inventory concurrency](docs/inventory-concurrency.md) |
| A transaction across services | Saga directed by the Order Service | [Saga pattern](docs/saga-pattern.md) |
| State changed but message lost | Transactional outbox | [Outbox](docs/saga-pattern.md#transactional-outbox) |
| Messages arriving twice | Deduplication in the consumer's transaction | [Idempotency](docs/saga-pattern.md#idempotency) |
| Payment result unknown | The provider decides before stock is released | [Payment timeout](docs/saga-pattern.md#payment-timeout) |
| Cancelled while being shipped | Fulfillment decides under a row lock, before money moves | [Compensation](docs/saga-pattern.md#compensation) |
| Webhooks lost, repeated or forged | Signature, deduplication and regular questions to the provider | [Payment Service](docs/saga-pattern.md#inside-the-payment-service) |
| A process that stopped | Alerts, and tools to retry a step or replay messages | [Operator recovery](docs/saga-pattern.md#operator-recovery) |

## Quick start

Requires Docker with Compose v2, and Bash (on Windows: WSL 2 or Git Bash).

```bash
scripts/init-env.sh        # creates .env with random secrets
docker compose up -d --build
scripts/verify-infra.sh    # tests database isolation, topics, Redis and telemetry
scripts/verify-api.sh      # tests the API through the gateway
scripts/verify-messages.sh # tests the messages this caused; needs Python with jsonschema
```

Open http://localhost:8000 to shop, and http://localhost:8000/admin to sign in with `IDENTITY_ADMIN_EMAIL` and `IDENTITY_ADMIN_PASSWORD` from `.env`. Payments use the simulator: no card is needed. The API is at http://localhost:8080/api/v1.

This starts the frontend, the API Gateway, Identity, Catalog, Cart, Inventory, Order, Payment, Fulfillment, Notification, Analytics, a payment simulator, PostgreSQL, two Redis instances, Kafka, Kafka UI, Prometheus, Grafana, Tempo and Mailpit. Addresses and troubleshooting are in [deployment.md](docs/deployment.md#development).

## Repository

```text
compose.yaml              Base infrastructure
compose.override.yaml     Development: local ports and tools, applied automatically
compose.prod.yaml         Single-host production settings
contracts/messages/       JSON Schema for every Kafka message
docs/                     Architecture and decision records
infra/                    PostgreSQL, Kafka, Prometheus, Grafana and Tempo configuration
scripts/                  Setup and verification
services/                 Backend services
frontend/                 Storefront and admin dashboard (React)
```

## Documentation

[Architecture](docs/architecture.md) ·
[Database](docs/database-design.md) ·
[API](docs/api-design.md) ·
[Events](docs/event-catalog.md) ·
[Order lifecycle](docs/order-lifecycle.md) ·
[Saga](docs/saga-pattern.md) ·
[Inventory](docs/inventory-concurrency.md) ·
[Security](docs/security.md) ·
[Deployment](docs/deployment.md) ·
[Testing](docs/testing.md) ·
[Decisions](docs/adr/README.md)

[TODO](TODO.md) · [Changelog](CHANGELOG.md) · [Project status](PROJECT_STATUS.md)
