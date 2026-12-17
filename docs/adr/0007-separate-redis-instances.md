# ADR 0007: Separate Redis instances for cache and cart

- **Status:** Accepted
- **Date:** 2026-12-16

## Context

Catalogue cache entries should be dropped when memory is short. Carts must not be. Redis applies one eviction policy to a whole instance, and using numbered databases does not change that.

## Decision

Run two instances: `redis-cache` (`allkeys-lru`, no persistence) and `redis-cart` (`noeviction`, append-only file).

## Alternatives

- **One instance with `volatile-lru`:** carts have an expiry time, so they would also be candidates for eviction.
- **One instance with `noeviction`:** a full cache would make cart updates fail.

## Consequences

- A busy catalogue cannot delete a customer's cart.
- It costs one more small container.
- When `redis-cart` is full, writes fail visibly. Its memory use needs an alert.
