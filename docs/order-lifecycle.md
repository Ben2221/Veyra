# Order lifecycle

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> INVENTORY_RESERVED: stock held
    PENDING --> FAILED: no stock
    PENDING --> CANCELLATION_PENDING: cancel requested

    INVENTORY_RESERVED --> PAYMENT_PENDING: payment ready
    INVENTORY_RESERVED --> FAILED: payment refused
    INVENTORY_RESERVED --> CANCELLATION_PENDING: cancel requested

    PAYMENT_PENDING --> CONFIRMED: paid and stock committed
    PAYMENT_PENDING --> FAILED: payment failed or expired
    PAYMENT_PENDING --> REFUND_PENDING: paid but stock lost
    PAYMENT_PENDING --> CANCELLATION_PENDING: cancel requested

    CONFIRMED --> PROCESSING: picking started
    CONFIRMED --> CANCELLATION_PENDING: cancel requested
    PROCESSING --> SHIPPED: shipment created
    PROCESSING --> CANCELLATION_PENDING: cancel requested
    SHIPPED --> DELIVERED: delivery confirmed

    CANCELLATION_PENDING --> CANCELLED: nothing was captured
    CANCELLATION_PENDING --> REFUND_PENDING: payment was captured
    CANCELLATION_PENDING --> SHIPPED: shipped first

    DELIVERED --> REFUND_PENDING: admin refund
    REFUND_PENDING --> REFUNDED: refund confirmed

    CANCELLED --> [*]
    FAILED --> [*]
    REFUNDED --> [*]
```

**Status:** `PROCESSING`, `SHIPPED` and `DELIVERED` need fulfillment, which follows in Phase 6. All other states are reached.

`DELIVERED` is normally the end of an order, but it stays open to an administrator's refund.

## What each state means

| State | Meaning | Stock | Money |
|---|---|---|---|
| `PENDING` | Accepted, waiting for stock | Requested | None |
| `INVENTORY_RESERVED` | Stock held, payment being prepared | Held | None |
| `PAYMENT_PENDING` | The customer can pay, or payment is being confirmed | Held | Possibly captured |
| `CONFIRMED` | Paid, waiting for the warehouse | Committed | Captured |
| `PROCESSING` | Being picked or packed | Committed | Captured |
| `SHIPPED` | Left the warehouse | Deducted | Captured |
| `DELIVERED` | Received | Deducted | Captured |
| `CANCELLATION_PENDING` | Asking the responsible service whether cancelling is still possible | Unchanged until answered | Unchanged until answered |
| `CANCELLED` | Ended without any money captured | Released | None |
| `FAILED` | Ended by a stock or payment failure | Released | None |
| `REFUND_PENDING` | Money is being returned | Released, unless the order was delivered | Being refunded |
| `REFUNDED` | Money returned | As above | Refunded |

An order cancelled after payment ends as `REFUNDED`. Its history still shows the cancellation.

## Rules

- `OrderStatus` in the Order Service holds the transition table, and only `Order.transitionTo` changes a status. `OrderStatusTest` compares the table with the diagram above.
- `CANCELLATION_PENDING` is passed at once if the order is known to be paid, because nothing has to be asked. The history shows both changes.
- A transition that is not in the diagram is rejected. From the API that means `409 INVALID_ORDER_STATE`. From a message, see below.
- Every transition writes a row to `order_status_history`, with its reason and the event that caused it, in the same transaction.

## Messages that do not match the state

A late or repeated message is normal in this system, so the saga classifies each one:

| Case | Example | Action |
|---|---|---|
| Already applied | A second `InventoryReserved` | Ignore |
| Superseded | `PaymentInitiated` after cancellation was requested | Record the payment ID; do not change the status |
| Meaningful but late | `PaymentSucceeded` while `CANCELLATION_PENDING` | Follow the defined path: refund |
| Impossible | `ShipmentCreated` for a `FAILED` order | Send to the dead letter topic and alert |
