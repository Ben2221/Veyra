# ADR 0012: Admin refunds go through the Order Service

- **Status:** Accepted
- **Date:** 2026-12-17

## Context

The brief defines `POST /payments/{id}/refund` for administrators. The path suggests the Payment Service. But a refund is only allowed for a delivered order, and the order must change to `REFUND_PENDING`. The Order Service alone knows and changes that status.

## Decision

The gateway routes this one path to the Order Service. It finds the order by its payment ID, checks the status, changes it and sends `RefundPayment`, all in one transaction. The Payment Service returns money only when the saga commands it.

## Alternatives

- **The Payment Service refunds and informs the Order Service:** if the order was not delivered, the money would already be gone.
- **The Payment Service asks the Order Service first:** this needs a new command in the opposite direction, and the administrator would not learn at once that the refund is refused.
- **A different path such as `/orders/{id}/refund`:** cleaner, but it departs from the brief for no benefit to the client.

## Consequences

- There is one way to return money, whether a customer cancels, stock is lost or an administrator decides.
- The order of the gateway's routes matters. `GatewayIT` tests it.
- A refund always covers the whole order. Partial refunds would need amounts per line in the saga.
- The stock of a delivered order does not come back by itself. Returned goods are counted with a stock adjustment.
