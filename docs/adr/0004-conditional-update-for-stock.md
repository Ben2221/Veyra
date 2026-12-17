# ADR 0004: Conditional update for stock reservation

- **Status:** Accepted
- **Date:** 2026-12-16

## Context

Many customers may try to buy the last units at the same moment. Overselling must be impossible.

## Decision

Reserve with one `UPDATE` whose `WHERE` clause requires enough available stock, at `READ COMMITTED`. Check constraints are the final guard. Redis takes no part in the decision. [inventory-concurrency.md](../inventory-concurrency.md) contains the analysis and the rejected alternatives.

## Consequences

- No retry loop, and the row is locked as briefly as possible.
- The rule is in SQL, not in the entity class. Stock quantities may change only through repository methods like this one, and JPA entities must not write those columns.
- Reservations of one SKU at one warehouse are serialised.
