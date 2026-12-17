# Veyra architecture

This document describes the target architecture. [PROJECT_STATUS.md](../PROJECT_STATUS.md) records which parts exist today.

## The problem that shapes the design

Placing an order touches three things that cannot share a transaction: stock in one database, an order in another, and money at an external payment provider. Any step can fail, be repeated, or finish late. The design follows from four rules:

1. **Each fact has one owner.** Only that service writes it, and only its database stores the authoritative copy.
2. **The owner of an irreversible action arbitrates races about it.** The payment provider decides whether a payment succeeded before it was cancelled. The Fulfillment Service decides whether an order shipped before it was cancelled. Nobody guesses from a timeout.
3. **Every message may arrive twice, and every handler must tolerate it.**
4. **Local state and the message announcing it commit together.** See [ADR 0003](adr/0003-polling-transactional-outbox.md).

## High-level architecture

```mermaid
flowchart TB
    Browser["Storefront and admin (React)"] --> Nginx
    Nginx --> GW["API Gateway"]

    GW --> Identity
    GW --> Catalog
    GW --> Cart
    GW --> Inventory
    GW --> Order
    GW --> Payment
    GW --> Fulfillment
    GW --> Notification
    GW --> Analytics

    Order -.-> Kafka{{"Kafka"}}
    Inventory -.-> Kafka
    Payment -.-> Kafka
    Fulfillment -.-> Kafka
    Catalog -.-> Kafka
    Cart -.-> Kafka
    Kafka -.-> Notification
    Kafka -.-> Analytics

    Payment --> Provider["Payment provider"]
    Provider -- "signed webhooks" --> Nginx
    Notification --> Mail["Email provider"]
```

Solid lines are synchronous HTTP or SMTP. Dotted lines are asynchronous.

## Services

| Service | Port | Owns | Does not own |
|---|---|---|---|
| API Gateway | 8080 | Routing, rate limits, correlation IDs, edge authentication | Any business rule or business data |
| Identity | 8081 | Accounts, password hashes, roles, refresh-token sessions, signing keys | Customer order data |
| Catalog | 8082 | Products, variants (SKUs), categories, **prices** | Stock; it keeps an approximate copy for display |
| Cart | 8083 | Active carts | Prices; it asks Catalog |
| Inventory | 8084 | **Stock quantities**, reservations, adjustments, transfers, warehouse choice | Warehouse details; it keeps a copy |
| Order | 8085 | Orders, status history, **the saga** | Stock, payments, shipments |
| Payment | 8086 | Payments, attempts, refunds, webhook log | Order status |
| Fulfillment | 8087 | Warehouses, capacity, picking, packing, shipments | Stock quantities |
| Notification | 8088 | Delivery log, order contact details | Any business state |
| Analytics | 8089 | Reporting projections | Any source of truth |

### Resolved overlaps in the brief

The brief gives some responsibilities to two services. Each needs one owner.

- **Warehouse allocation.** The brief places allocation in Fulfillment. Veyra runs it in **Inventory**, at reservation time, because stock is reserved at a specific warehouse. Choosing the warehouse later could pick one that holds no reserved stock. Fulfillment publishes capacity in `WarehouseUpdated`, and the allocator uses it. See [ADR 0005](adr/0005-allocate-warehouse-at-reservation.md).
- **Analytics.** The brief's phases do not mention it. It is built in Phase 6, because the admin dashboard of Phase 7 needs its reports.
- **Stock transfers.** Inventory owns them because they change quantities. Fulfillment staff call the Inventory API.
- **Warehouse records.** Fulfillment owns names, addresses and capacity. `GET /warehouses/{id}/inventory` belongs to Inventory because it returns stock.

## Communication

```mermaid
flowchart LR
    subgraph HTTP["Synchronous: the caller needs an answer now"]
        direction LR
        O1[Order] -- "cart contents" --> Ca1[Cart]
        O1 -- "authoritative prices" --> C1[Catalog]
        Ca1 -- "current prices" --> C1
    end
    subgraph Commands["Kafka commands: one intended handler"]
        direction LR
        O2[Order saga] -.-> I2[Inventory]
        O2 -.-> P2[Payment]
        O2 -.-> F2[Fulfillment]
    end
    subgraph Events["Kafka events: facts for anyone"]
        direction LR
        I3[Inventory] -.-> O3[Order saga]
        P3[Payment] -.-> O3
        F3[Fulfillment] -.-> O3
        All3[All producers] -.-> N3[Notification, Analytics]
    end
```

The rule for choosing: use HTTP only if the caller cannot continue without the answer. That leaves three kinds of internal HTTP call, all of them reads. (Services also fetch Identity's public signing keys, which they cache.) Every state change between services goes through Kafka, so a service that is down delays work instead of losing it.

If Catalog or Cart is down, checkout returns `503` before anything is written, and the customer can safely retry. Calls have a 2 second timeout, one retry if the connection is refused, and a circuit breaker. `InternalClient` in `platform-common` implements this for Cart and Order: after half of at least 10 calls fail, it stops calling the service for 10 seconds and answers `503` at once.

### Checkout prices

The checkout request carries the total the customer saw. The Order Service recalculates it from Catalog prices and returns `409 PRICE_CHANGED` if they differ. The submitted total is only ever compared, never used.

## Database ownership

See [database-design.md](database-design.md#ownership). Locally, one PostgreSQL server holds eight databases with eight roles, and no role can connect to another service's database.

## Consistency model

| Scope | Guarantee |
|---|---|
| Inside one service | ACID transaction |
| Stock | Strong. The conditional update and check constraints in Inventory decide |
| Order across services | Eventual, driven to a final state by the saga |
| Availability shown in the catalogue | Eventual. Checkout can still report that an item sold out |
| Analytics | Eventual |

## Versions

Infrastructure versions are pinned in the Compose files. They were confirmed against the public registries on 2026-12-16.

| Component | Version | Reason |
|---|---|---|
| PostgreSQL | 17.12 | Supported until November 2029; a conservative choice over 18 and 19 |
| Redis | 8.10.5 | Current maintained line |
| Kafka | 4.3.2 | KRaft only, so no ZooKeeper. One minor release behind the newest |
| Kafka UI | kafbat 1.5.1 | Maintained fork of the inactive provectus project |
| Prometheus | 3.13.7 | Supported until July 2027; neighbouring releases have much shorter support |
| Grafana | 13.3.3 | Supported until July 2027 |
| Tempo | 2.10.11 | Trace storage. Nothing here needs version 3 |
| Mailpit | 1.34.1 | Development only |

Application services use Spring Boot 4.1 and Java 25; see [ADR 0011](adr/0011-spring-boot-version.md). The versions are pinned in `services/pom.xml`:

| Component | Version | Reason |
|---|---|---|
| Spring Boot | 4.1.3 | [ADR 0011](adr/0011-spring-boot-version.md) |
| Spring Cloud | 2025.1.5 | Built for Boot 4.0 and declared compatible with 4.1. The 2026.0 release needs Boot 4.2 |
| springdoc | 3.1.1 | The line built for Boot 4.1 |
| Tomcat | 11.0.29 | Overrides 11.0.27 from Boot 4.1.3, which has two critical vulnerabilities |
| BouncyCastle | 1.87 | Needed for Argon2 password hashing |
| Resilience4j | 2.3.0 | Circuit breaker; version managed by Spring Cloud |
| lz4-java, snappy-java | 1.11.4, 1.1.10.9 | Override the versions that kafka-clients 4.2.2 brings, which have high vulnerabilities |

Every servlet service uses `platform-common` for errors, correlation IDs, token checks and audit records. The gateway is reactive and does not. Services that use Kafka add `platform-messaging` for the outbox, deduplication and dead letters. `payment-simulator` is a development tool and not one of the ten services.

## Risks

| Risk | Consequence | Mitigation |
|---|---|---|
| Free support for Spring Boot 4.1 ends on 2027-07-31 | Known vulnerabilities would stay open | Plan the move to a later 4.x release before then ([ADR 0011](adr/0011-spring-boot-version.md)) |
| Ten JVMs plus Kafka on one laptop | The full stack may exceed the memory WSL 2 gets by default, which is half of the machine | Memory limits on every container. Measured in Phase 6: 4.7 GiB for the infrastructure and all ten services |
| A popular SKU is one database row | Reservations for it are serialised | Accepted. [inventory-concurrency.md](inventory-concurrency.md#throughput-limit) describes the next step |
| A stuck saga | Stock or money stays held | Deadlines on every waiting step, an alert for orders that need attention, and [operator tools](saga-pattern.md#operator-recovery) |
| Only a simulated payment provider exists | Veyra cannot take real payments, and a real provider may behave differently | The provider is behind one interface ([ADR 0009](adr/0009-payment-provider.md)). The service refuses to start in production |
| Single local Kafka broker | No tolerance for broker loss | Development only. Production uses three brokers; see [deployment.md](deployment.md) |
| Repeated infrastructure code (outbox, deduplication) in many services | Drift and repeated bugs | One small shared library containing only technical code, never domain types |
| Scope: ten services and two frontends | An unfinished platform | Each phase ends in something that works; later phases do not start early |
