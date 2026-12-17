# Backend services

The API Gateway, Identity, Catalog, Cart, Inventory, Order and Payment exist. The others follow in later phases. Responsibilities and ports are listed in [architecture.md](../docs/architecture.md#services).

## Layout

```text
services/
  pom.xml                    Maven parent: versions and shared build rules
  platform-common/           Technical code only: errors, security, audit, calls to other services
  platform-messaging/        Technical code only: outbox, deduplication, dead letters, tracing through Kafka
  platform-test/             Containers, Kafka access and tokens for integration tests
  payment-simulator/         Stands in for a payment provider in development and tests
  api-gateway/
  identity-service/
  catalog-service/
  cart-service/
  inventory-service/
  order-service/
  payment-service/
  fulfillment-service/
  notification-service/
  analytics-service/
```

Run everything with `mvn verify` in this directory. CI and the Dockerfiles add `-s maven-settings.xml`, which downloads from a mirror of Maven Central. That needs Java 25, Maven and Docker.

Most services so far are organised by feature (`account`, `session`, `product`, `stock`, `reservation`). Inventory and Payment use plain SQL instead of JPA, because their correctness lies in single statements and locks that must be visible. Order, with its larger domain, uses layers:

```text
order-service/
  Dockerfile
  pom.xml
  src/main/java/com/veyra/order/
    api/                     Controllers and DTOs
    application/             Use cases and transaction boundaries
    domain/                  Entities, state machine, business rules
    infrastructure/          Repositories, Kafka, HTTP clients
  src/main/resources/db/migration/
  src/test/java/
```

`platform-common` and `platform-messaging` must never contain domain types, DTOs or message payload classes. Sharing those would force services to be released together.
