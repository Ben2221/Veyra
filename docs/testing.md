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
| Running system | `scripts/verify-api.sh` | Main user actions through the gateway, from cart to delivery and refund, the emails in Mailpit, the reports, outages of Inventory and of the payment provider, and traces across services and Kafka | Phase 2 |
| Real messages | `scripts/verify-messages.sh` | Every message the running stack sent matches its schema, topic and key; no dead letters | Phase 4 |
| Unit | JUnit 5, Mockito | Transition table, pricing, allocation ranking | Phase 2 |
| Repository | Testcontainers | Queries, constraints, migrations | Phase 2 |
| API and security | Spring Boot Test, REST Assured | Validation, errors, roles, ownership | Phase 2 |
| Concurrency | Testcontainers, `ExecutorService` | [Overselling](inventory-concurrency.md#required-test), simultaneous cart changes, repeated requests | Phase 3 |
| Messaging | Testcontainers Kafka | Outbox, deduplication, retries, dead letters | Phase 4 |
| Saga and webhooks | Testcontainers, payment simulator | Every compensation, races, lost, repeated and forged webhooks, provider outage | Phase 5 |
| Emails | Testcontainers with Mailpit | Text, order of arrival, repeated events, mail server outage | Phase 6 |
| Component | Vitest, React Testing Library | Catalogue, product, cart, sign-in, checkout and payment, admin guards, refunds and fulfillment, charts; loading, error and empty states; the API client's refresh and error handling | Phase 7 |
| End to end | Playwright, on the running stack | A new customer orders and pays, the warehouse picks, packs, ships and delivers in the admin area, the customer sees the delivery; a declined payment followed by a successful one | Phase 7 |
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

| Item | Test |
|---|---|
| 1 | `MessagingIT` |
| 2 | `CheckoutIT` |
| 3 | `PaymentIT`, and `verify-api.sh` on the running stack |
| 4 | `ReservationIT` for the stock and `PaymentSagaIT` for the order. No test runs both services together with an expired reservation |
| 5 | `FulfillmentIT` and `FulfillmentSagaIT`, each from its own side, with real simultaneous requests |
| 6 | `verify-api.sh` |
| 7 | `InventoryMessagingIT` |

## Payment simulator

`services/payment-simulator` is a small payment provider for development and tests. It creates, cancels and refunds payments, and sends signed webhooks that it repeats if they are not accepted. The Payment Service talks to it over HTTP, as it would to a real one. It keeps payments in memory, so a restart forgets them, and orders with an unfinished payment can then never end. Reset the development data in that case.

The customer chooses what happens with `scenario`:

| Scenario | Effect |
|---|---|
| `APPROVE` | The payment succeeds |
| `DECLINE` | This attempt fails, and the customer can try again |
| `APPROVE_WITHOUT_WEBHOOK` | The payment succeeds, but the webhook is lost |
| `APPROVE_WITH_REPEATED_WEBHOOK` | The webhook arrives ten times |
| `APPROVE_BUT_REJECT_FIRST_REFUND` | The payment succeeds, and its first refund fails |

The simulator follows our own idea of a provider. Tests against it cannot show how a real one behaves.

## Running the checks

```bash
python scripts/validate_contracts.py    # needs the jsonschema package
(cd services && mvn verify)             # needs Java 25, Maven and Docker
scripts/verify-infra.sh                 # needs the running stack
scripts/verify-api.sh                   # needs the running stack
scripts/verify-messages.sh              # after verify-api.sh; needs the jsonschema package
(cd frontend && npm test)               # component tests; needs Node.js 24
(cd frontend && npm run e2e)            # needs the running stack; see frontend/README.md
```

Component tests replace Axios's HTTP adapter, so the real API client, its interceptors and its error mapping run in every test. They do not check layout; screens were also inspected in Chrome in both themes and at a phone's width, against mocked answers.

Without Java or Docker, push a branch named `phase-*`. The workflow `services.yml` runs the tests and scans the images, `frontend.yml` checks, tests and builds the frontend and scans its image, and `platform.yml` starts the stack, runs the other scripts and then the Playwright tests. Their report, with a screenshot of each stage, is kept as the `playwright-report` artifact.

## Results

The Phase 6 run on 2026-12-17 had 238 tests, none failed or skipped. Coverage has not been measured.
