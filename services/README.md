# Backend services

No service exists yet. Phase 2 starts with Identity, the API Gateway and Catalog. Responsibilities and ports are listed in [architecture.md](../docs/architecture.md#services).

## Planned layout

```text
services/
  pom.xml                    Maven parent: versions and shared build rules
  platform-common/           Technical code only: outbox, deduplication, errors, tracing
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

Inside a service:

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
