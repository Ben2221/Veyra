# Backend services

The API Gateway, Identity, Catalog, Cart and Inventory exist. The others follow in later phases. Responsibilities and ports are listed in [architecture.md](../docs/architecture.md#services).

## Layout

```text
services/
  pom.xml                    Maven parent: versions and shared build rules
  platform-common/           Technical code only: errors, security, audit; later outbox and deduplication
  platform-test/             Containers and tokens for integration tests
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

Run everything with `mvn verify` in this directory. That needs Java 25, Maven and Docker.

The services so far are organised by feature (`account`, `session`, `product`, `stock`, `reservation`). Inventory uses plain SQL instead of JPA, because its correctness lies in single statements, locks and savepoints that must be visible. Services with a larger domain use layers:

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

`platform-common` must never contain domain types, DTOs or message payload classes. Sharing those would force services to be released together.
