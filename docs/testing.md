# Testing

## Principles

- Infrastructure behaviour is tested against real PostgreSQL, Redis and Kafka through Testcontainers. An in-memory database has different locking, so it cannot prove anything about overselling.
- Every failure path in [saga-pattern.md](saga-pattern.md) has a test.
- Results and coverage are reported only from an actual run.

## Layers

| Layer | Tools | Covers | From |
|---|---|---|---|
| Contract | `scripts/validate_contracts.py` | Schemas, examples, topics and documentation agree | Phase 1 |
| Infrastructure | `scripts/verify-infra.sh` | Database isolation, topics, Redis policies, telemetry | Phase 1 |
| Unit | JUnit 5, Mockito | Transition table, pricing, allocation ranking | Phase 2 |
| Repository | Testcontainers | Queries, constraints, migrations | Phase 2 |
| API and security | Spring Boot Test, REST Assured | Validation, errors, roles, ownership | Phase 2 |
| Concurrency | Testcontainers, `ExecutorService` | [Overselling](inventory-concurrency.md#required-test) | Phase 3 |
| Messaging | Testcontainers Kafka | Outbox, deduplication, retries, dead letters | Phase 4 |
| Saga and webhooks | Simulated payment provider | Every compensation, duplicates, delays | Phase 5 |
| Component | React Testing Library | Forms and loading, error and empty states | Phase 7 |
| End to end | Playwright | Order placement through the browser | Phase 7 |
| Load | Selected in Phase 8 | Throughput limits | Phase 8 |

Testcontainers needs a running Docker engine, so Docker becomes a hard requirement for development from Phase 2.

## Failure tests that must exist

1. The service stops after publishing to Kafka but before marking the outbox row. The message is sent twice and has one effect.
2. Two identical `POST /orders` requests at once create one order.
3. The same webhook arrives ten times. One payment event results.
4. Payment succeeds after the reservation expired, both with and without remaining stock.
5. The customer cancels while the order is being shipped. Exactly one outcome wins.
6. Inventory is down while orders arrive. They complete after it returns.
7. `ReleaseInventory` arrives before `ReserveInventory`. No stock stays held.

## Running the Phase 1 checks

```bash
python scripts/validate_contracts.py    # needs the jsonschema package
scripts/verify-infra.sh                 # needs the running stack
```

The GitHub Actions workflow `foundation.yml` is set up to run both on a clean machine.
