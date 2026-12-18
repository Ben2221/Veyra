# Architecture decision records

Each record explains one decision, its alternatives and its cost. An accepted record is not rewritten; a new one replaces it.

| ADR | Decision | Status |
|---|---|---|
| [0001](0001-microservices-and-database-ownership.md) | Microservices with one database each | Accepted |
| [0002](0002-orchestrated-saga-over-kafka.md) | Orchestrated saga over Kafka | Accepted |
| [0003](0003-polling-transactional-outbox.md) | Polling transactional outbox | Accepted |
| [0004](0004-conditional-update-for-stock.md) | Conditional update for stock reservation | Accepted |
| [0005](0005-allocate-warehouse-at-reservation.md) | Allocate the warehouse at reservation | Accepted |
| [0006](0006-json-schema-contracts.md) | JSON Schema contracts in the repository | Accepted |
| [0007](0007-separate-redis-instances.md) | Separate Redis instances for cache and cart | Accepted |
| [0008](0008-token-strategy.md) | Signed access tokens with rotating refresh tokens | Accepted |
| [0009](0009-payment-provider.md) | A payment provider interface, with a simulator first | Accepted |
| [0010](0010-trace-storage.md) | Tempo for traces, without a collector | Accepted |
| [0011](0011-spring-boot-version.md) | Spring Boot version | Accepted |
| [0012](0012-admin-refund-through-the-order-service.md) | Admin refunds go through the Order Service | Accepted |
| [0013](0013-analytics-stores-facts.md) | Analytics stores facts, not totals | Accepted |
| [0014](0014-one-frontend-behind-nginx.md) | One frontend, served by Nginx on the API's origin | Proposed |
