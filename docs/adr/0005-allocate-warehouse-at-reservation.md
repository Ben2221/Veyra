# ADR 0005: Allocate the warehouse at reservation

- **Status:** Proposed
- **Date:** 2026-12-16

## Context

The brief assigns warehouse allocation to the Fulfillment Service, based on stock and capacity. Stock, however, is reserved at a specific warehouse, and this happens before payment.

## Decision

The Inventory Service chooses the warehouse in the reservation transaction. Fulfillment remains the owner of warehouse details and capacity, and publishes them in `WarehouseUpdated`. Inventory keeps a copy for ranking.

**This departs from the brief.**

## Alternatives

- **Fulfillment chooses after payment:** it could pick a warehouse without the reserved stock, and the reservation would have to move.
- **Fulfillment chooses before reservation:** adds a saga step and works from outdated stock, so reservations fail more often and must be repeated.

## Consequences

- The choice and the reservation cannot disagree.
- Capacity information may be slightly old, so a warehouse can exceed its daily capacity a little. That delays work but breaks nothing. Stock is always exact.
