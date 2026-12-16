# Architecture decision records

Each record explains one decision, its alternatives and its cost. Records marked *Proposed* become *Accepted* when Phase 1 is approved. An accepted record is not rewritten; a new one replaces it.

| ADR | Decision | Status |
|---|---|---|
| [0001](0001-microservices-and-database-ownership.md) | Microservices with one database each | Proposed |
| [0002](0002-orchestrated-saga-over-kafka.md) | Orchestrated saga over Kafka | Proposed |
| [0003](0003-polling-transactional-outbox.md) | Polling transactional outbox | Proposed |
| [0004](0004-conditional-update-for-stock.md) | Conditional update for stock reservation | Proposed |
| [0005](0005-allocate-warehouse-at-reservation.md) | Allocate the warehouse at reservation | Proposed |
| [0006](0006-json-schema-contracts.md) | JSON Schema contracts in the repository | Proposed |
| [0007](0007-separate-redis-instances.md) | Separate Redis instances for cache and cart | Proposed |
| [0008](0008-token-strategy.md) | Signed access tokens with rotating refresh tokens | Proposed |
| [0009](0009-payment-provider.md) | Stripe test mode and a simulated provider | Proposed |
| [0010](0010-trace-storage.md) | Tempo for traces, without a collector | Proposed |
| [0011](0011-spring-boot-version.md) | Spring Boot version | **Open** |
