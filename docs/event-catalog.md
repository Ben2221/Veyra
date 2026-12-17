# Event catalogue

Every Kafka message in Veyra. The schemas in [contracts/messages](../contracts/messages) define the payloads, and [registry.json](../contracts/messages/registry.json) is the machine-readable form of this page. `python scripts/validate_contracts.py` checks that they agree.

**Status:** Catalog, Inventory and Order publish; Cart, Catalog, Inventory and Order consume. `OrderConfirmed` is consumed by Cart but not published before Phase 5. Payment, fulfillment and warehouse messages are contracts only. CI validates every message that the running stack sends against these schemas (`scripts/verify-messages.sh`).

Products that existed before Phase 4, including the development seed, have never been announced. Analytics will need another way to learn of them in Phase 6.

## Envelope

```json
{
  "eventId": "0197a1c0-0000-7000-8000-000000000101",
  "eventType": "InventoryReserved",
  "eventVersion": 1,
  "aggregateId": "0197a1c0-0000-7000-8000-000000000003",
  "occurredAt": "2026-12-16T10:15:30Z",
  "correlationId": "0197a1c0-0000-7000-8000-000000000100",
  "causationId": "0197a1c0-0000-7000-8000-000000000099",
  "payload": {}
}
```

- `correlationId` stays the same for a whole business flow. `causationId` is the `eventId` of the message that directly caused this one. Together they rebuild the chain of messages for an order.
- `aggregateId` is the entity the message is about. The partition key can differ: `PaymentSucceeded` is about a payment but is keyed by order.
- The trace context travels in the Kafka header `traceparent`, not in the envelope.

## Commands and events

An **event** is a fact. Its producer owns the topic and does not know who listens. A **command** asks one service to act. The receiving service owns the topic. Only the order saga sends commands.

## Flow

```mermaid
flowchart LR
    O[Order]
    I[Inventory]
    P[Payment]
    F[Fulfillment]
    C[Catalog]
    Ca[Cart]
    N[Notification]
    A[Analytics]

    O -- inventory.commands --> I
    O -- payment.commands --> P
    O -- fulfillment.commands --> F
    I -- inventory.events --> O
    P -- payment.events --> O
    F -- fulfillment.events --> O
    F -- fulfillment.events --> I
    F -- fulfillment.warehouse.events --> I
    I -- inventory.stock.events --> C
    O -- order.events --> Ca
    O -- order.events --> N
    P -- payment.events --> N
    F -- fulfillment.events --> N
    C -- catalog.events --> A
    O -- order.events --> A
    P -- payment.events --> A
    F -- fulfillment.events --> A
    I -- inventory.stock.events --> A
```

Topic names are shortened here; each one starts with `veyra.`. Analytics also consumes `inventory.events` and `fulfillment.warehouse.events`.

## Ordering

Kafka orders messages within one partition, and messages with the same key share a partition.

- **Guaranteed:** messages with the same key in the same topic stay in order.
- **Not guaranteed:** any order between different topics. `PaymentSucceeded` may reach Notification before `OrderCreated`. Consumers must handle that, for example by retrying until the order is known.

All saga topics use `orderId` as the key, so one order is handled step by step while different orders run in parallel.

Product, stock and warehouse messages carry the full current state and a version. A consumer ignores any version that is not newer than the one it holds.

## Versioning

- Adding an optional field is compatible and keeps the version. Consumers must ignore fields they do not know.
- Removing or renaming a field, changing its type or meaning, or making it required needs a new major version, with its own schema file and a new `eventVersion`.
- Producers publish both versions until every consumer has moved.
- A consumer sends an unknown major version to its dead letter topic.
- Adding a value to an enumeration can break consumers. Treat it as a new version unless all consumers already handle unknown values.

## Messages

† marks messages added to those in the brief, because the saga, catalogue availability or warehouse allocation needs them.

### `veyra.catalog.events`

Partition key: `productId`

| Message | Producer | Consumers | Meaning |
|---|---|---|---|
| `ProductCreated` | catalog | analytics | A product was added to the catalogue. |
| `ProductUpdated` | catalog | analytics | Full product state after a change. Archiving is an update with status ARCHIVED. |

### `veyra.inventory.commands`

Partition key: `orderId`

| Message | Producer | Consumers | Meaning |
|---|---|---|---|
| `ReserveInventory` † | order | inventory | Hold stock for every line, or for none. |
| `CommitReservation` † | order | inventory | Payment succeeded: make the hold permanent so that it can no longer expire. |
| `ReleaseInventory` † | order | inventory | Compensation: return held or committed stock. Valid even if no reservation exists yet. |

### `veyra.inventory.events`

Partition key: `orderId`

| Message | Producer | Consumers | Meaning |
|---|---|---|---|
| `InventoryReserved` | inventory | order | All lines are held at one warehouse until expiresAt. |
| `InventoryReservationFailed` | inventory | order, analytics | Nothing was held. |
| `InventoryCommitted` † | inventory | order | The reservation is permanent. If the hold had expired, stock was re-acquired, so warehouseId may differ from InventoryReserved. |
| `InventoryCommitFailed` † | inventory | order, analytics | The hold expired and the stock could not be re-acquired. The paid order must be refunded. |
| `InventoryReleased` | inventory | order | Held or committed stock is available again. |

### `veyra.inventory.stock.events`

Partition key: `sku`

| Message | Producer | Consumers | Meaning |
|---|---|---|---|
| `StockLevelChanged` † | inventory | catalog, analytics | Absolute stock level of one SKU at one warehouse. Consumers keep the highest stockVersion. |

### `veyra.order.events`

Partition key: `orderId`

| Message | Producer | Consumers | Meaning |
|---|---|---|---|
| `OrderCreated` | order | notification, analytics | An order was accepted. This is the only message that carries the contact email. |
| `OrderConfirmed` | order | cart, notification, analytics | The order is paid and its stock is committed. |
| `OrderCancelled` | order | notification, analytics | Cancellation is certain. A refund may still be in progress. |
| `OrderFailed` † | order | notification, analytics | The order ended without payment being captured. |

### `veyra.payment.commands`

Partition key: `orderId`

| Message | Producer | Consumers | Meaning |
|---|---|---|---|
| `InitiatePayment` † | order | payment | Create a payment for the authoritative order total. |
| `CancelPayment` † | order | payment | Close the payment if it has not succeeded. The provider decides; the reply is PaymentFailed or PaymentSucceeded. |
| `RefundPayment` † | order | payment | Refund a captured payment. refundId is the idempotency key. |

### `veyra.payment.events`

Partition key: `orderId`

| Message | Producer | Consumers | Meaning |
|---|---|---|---|
| `PaymentInitiated` | payment | order | The provider is ready to accept payment. |
| `PaymentSucceeded` | payment | order, notification, analytics | Funds were captured, as confirmed by the provider. |
| `PaymentFailed` | payment | order, notification, analytics | Terminal: this payment can no longer succeed. A single declined card is not terminal and is not published. |
| `RefundInitiated` | payment | order | The provider accepted the refund request. |
| `RefundCompleted` | payment | order, notification, analytics | The provider confirmed the refund. |
| `RefundFailed` † | payment | order, analytics | Retries are exhausted or the provider rejected the refund. An operator must act. |

### `veyra.fulfillment.commands`

Partition key: `orderId`

| Message | Producer | Consumers | Meaning |
|---|---|---|---|
| `FulfillmentRequested` | order | fulfillment | Pick, pack and ship this order. A command in meaning; the name comes from the product brief. |
| `CancelFulfillment` † | order | fulfillment | Stop fulfillment if the order has not shipped. The Fulfillment Service decides. |

### `veyra.fulfillment.events`

Partition key: `orderId`

| Message | Producer | Consumers | Meaning |
|---|---|---|---|
| `FulfillmentStarted` † | fulfillment | order, analytics | Picking began. |
| `FulfillmentCancelled` † | fulfillment | order, analytics | Fulfillment stopped before shipment. |
| `FulfillmentCancellationRejected` † | fulfillment | order | The order had already shipped. |
| `ShipmentCreated` | fulfillment | order, inventory, notification, analytics | Goods left the warehouse. Inventory deducts on-hand stock. |
| `ShipmentDelivered` | fulfillment | order, notification, analytics | The shipment reached the customer. |

### `veyra.fulfillment.warehouse.events`

Partition key: `warehouseId`

| Message | Producer | Consumers | Meaning |
|---|---|---|---|
| `WarehouseUpdated` † | fulfillment | inventory, analytics | Full warehouse state after creation or change, including current load. |

## Personal data

`OrderCreated` is the only message with an email address and `FulfillmentRequested` the only one with a postal address. Notification stores the contact from `OrderCreated` and looks it up when later events arrive. This keeps personal data in two topics, each with 7 day retention.
