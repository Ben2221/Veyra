# Order saga, outbox and failure handling

**Status:** implemented, with every compensation, the deadlines and the operator tools. The only payment provider so far is the simulator ([ADR 0009](adr/0009-payment-provider.md)).

The Order Service orchestrates the saga. It stores the current step in `order_sagas`, sends commands over Kafka and reacts to the replies. [ADR 0002](adr/0002-orchestrated-saga-over-kafka.md) explains why orchestration was chosen over choreography.

## Successful order

```mermaid
sequenceDiagram
    autonumber
    actor C as Customer
    participant O as Order
    participant I as Inventory
    participant P as Payment
    participant X as Payment provider
    participant F as Fulfillment
    participant N as Notification

    C->>O: POST /orders with Idempotency-Key
    O->>O: Check cart and prices, save PENDING
    O-->>C: 201 Created
    O-)I: ReserveInventory
    I-)O: InventoryReserved
    Note over O: INVENTORY_RESERVED
    O-)P: InitiatePayment
    P->>X: Create payment
    P-)O: PaymentInitiated
    Note over O: PAYMENT_PENDING
    C->>P: POST /payments
    P-->>C: Client secret
    C->>X: Pay
    X->>P: Signed webhook
    P-)O: PaymentSucceeded
    O-)I: CommitReservation
    I-)O: InventoryCommitted
    Note over O: CONFIRMED
    O-)F: FulfillmentRequested
    O-)N: OrderConfirmed
    F-)O: FulfillmentStarted
    Note over O: PROCESSING
    F-)O: ShipmentCreated
    Note over O: SHIPPED
    F-)I: ShipmentCreated
    F-)O: ShipmentDelivered
    Note over O: DELIVERED
```

Fulfillment also informs Notification, which writes to the customer about every step that matters to them.

### The added commit step

The brief confirms the order directly after payment. Veyra adds `CommitReservation` in between. A reservation expires so that abandoned checkouts do not hold stock forever, and a payment can succeed just as that happens. Without the extra step, an order could be confirmed for stock that had already been sold to someone else.

If the hold has expired, Inventory tries to take the stock again in the same transaction. If that fails, it replies `InventoryCommitFailed` and the saga refunds the customer.

## Compensation

| Failure | Response | Final state |
|---|---|---|
| Not enough stock | Nothing to undo | `FAILED` |
| Payment fails for good | `ReleaseInventory` | `FAILED` |
| Paid, but the stock was lost | `RefundPayment` | `REFUNDED` |
| The provider refuses to create the payment | `ReleaseInventory` | `FAILED` |
| Cancelled before a payment was requested | `ReleaseInventory` | `CANCELLED` |
| Cancelled while payment is open | `CancelPayment`, then `ReleaseInventory`; also `RefundPayment` if it had succeeded | `CANCELLED` or `REFUNDED` |
| Cancelled after confirmation, not shipped | `CancelFulfillment`, then `ReleaseInventory` and `RefundPayment` | `REFUNDED` |
| Cancelled, but already shipped | Reject the cancellation | `SHIPPED` |
| Refund fails | Retry, then flag for an operator | Stays `REFUND_PENDING` |

One declined card is not a failed payment. The customer can try another card until the payment window closes.

Once an order is confirmed, only Fulfillment knows whether it has left. The saga therefore sends `CancelFulfillment` first and moves neither goods nor money until it has the answer. Fulfillment locks its order for a shipment and for a cancellation, so exactly one of them wins. If it refuses, the order continues as `SHIPPED`.

When a paid order is cancelled, `ReleaseInventory` and `RefundPayment` are sent in the same transaction, and the saga waits only for the refund. Inventory cannot refuse the release, and a technical failure there ends in a dead letter, which raises an alert. The customer's money does not wait for it.

A payment that succeeds for an order that has already failed should be impossible, because an order fails only after the provider has closed its payment. If it happens anyway, the message goes to the dead letter topic, because ignoring it would hide that somebody paid for nothing.

## Payment timeout

```mermaid
sequenceDiagram
    participant O as Order
    participant P as Payment
    participant X as Payment provider
    participant I as Inventory

    Note over O: 15 minute payment window ends
    O-)P: CancelPayment
    P->>X: Cancel this payment
    alt Cancelled
        X-->>P: Cancelled
        P-)O: PaymentFailed, reason EXPIRED
        O-)I: ReleaseInventory
        Note over O: FAILED
    else The customer had already paid
        X-->>P: Cannot cancel, already succeeded
        P-)O: PaymentSucceeded
        O-)I: CommitReservation
    else Provider unreachable
        P->>P: Retry with backoff, report nothing
        Note over O: Still PAYMENT_PENDING, operator alerted
    end
```

A timeout means "unknown", not "failed". Releasing stock on a timeout alone could sell the goods of a customer who has paid. Asking the provider to cancel settles the question, because afterwards the payment can no longer succeed.

A customer's cancellation takes the same way: the saga closes the payment first and releases the stock afterwards.

## Inside the Payment Service

No transaction stays open while the service waits for the provider, so every call has three parts:

1. A transaction claims one due row with `FOR UPDATE SKIP LOCKED` and already schedules its next attempt.
2. The provider is called without a transaction. The ID of the payment or refund is the idempotency key, so a repeated call has no second effect.
3. A transaction locks the payment, records the answer and writes the event to the outbox.

After a crash between these parts, the row becomes due again. An unreachable provider leads to another attempt after 15 seconds, then 30, and so on up to 8 minutes. Creating and cancelling a payment is tried without limit. A refund is given up after 10 attempts, about 40 minutes, because an operator can then make it by hand.

**Webhooks** are checked, stored and answered at once, and processed by a job. The primary key makes a repeated webhook harmless. A webhook that contradicts what Veyra knows, such as a success with a different amount, is tried 10 times and then raises an alert.

**Reconciliation:** webhooks can be lost. The service therefore asks the provider every 60 seconds about each open payment and each refund in progress. Webhooks make the result fast; reconciliation makes it certain.

## Deadlines

Each handler first locks the order's row. Replies, cancellations and deadlines for one order therefore act one after another, and each decides by the status it finds. The deadline job takes the same lock first, so the two cannot deadlock.

A scheduled job in the Order Service checks every 5 seconds for sagas past their deadline, using `FOR UPDATE SKIP LOCKED`, so several instances can run it safely.

| Waiting for | Deadline | When it passes |
|---|---|---|
| Reply to `ReserveInventory`, `InitiatePayment`, `CommitReservation`, `CancelFulfillment` or `ReleaseInventory` | 60 s | Resend the command. After 5 attempts, set `needs_attention` |
| Customer payment | 15 min | Send `CancelPayment` |
| Reply to `CancelPayment` | 2 min | Resend, with increasing delay, until answered. Alert after 5 attempts |
| Warehouse work | None | Picking can take days. `GET /fulfillment/orders` shows the oldest work first |
| `RefundCompleted` | 24 h, or an earlier `RefundFailed` | Set `needs_attention` |

A late reply still continues the saga and clears `needs_attention`. If a resent `ReserveInventory` succeeds after the order has already failed or been cancelled, the saga releases the stock again.

A resent command is a new message with a new `eventId`, because the original ID might already be recorded as processed. The handler recognises it by its business key, such as the order ID, and repeats its earlier reply. A reservation lasts 30 minutes, twice the payment window, so expiry is a safety net and not the normal way stock is released.

## Transactional outbox

Writing to the database and then to Kafka can fail between the two. Instead, the message is written to `outbox_messages` in the business transaction, and a publisher sends it afterwards, usually within half a second.

```mermaid
flowchart LR
    T["One transaction:<br/>state change + outbox row"] --> DB[(Service database)]
    DB --> Pub["Publisher<br/>one active per service"]
    Pub -->|acks=all| K{{Kafka}}
    K --> Con["Consumer transaction:<br/>processed_messages + state change"]
```

**Delivery guarantee:** at least once from producer to consumer. Combined with the consumer's deduplication row, the *effect* on the consumer's database happens once. Effects outside a database, such as sending an email, can in rare cases repeat.

**Publisher loop:**

1. Begin a transaction and call `pg_try_advisory_xact_lock`. If another instance holds the lock, stop.
2. Read up to 100 unpublished rows in `id` order.
3. Send them with an idempotent producer and wait for every acknowledgement.
4. Mark the acknowledged rows as published, and commit.

| Problem | Behaviour |
|---|---|
| Publisher crashes before sending | The rows are still unpublished; the next run sends them |
| Publisher crashes after sending but before committing | The rows are sent again; consumers deduplicate by `eventId` |
| Kafka is down | Business transactions continue and the outbox grows. A metric tracks the age of the oldest row. Failures during an outage do not count as attempts, so a long one parks nothing |
| One message can never be sent, for example because it is too large | It is parked after 10 attempts with an alert. Later rows with the same partition key wait behind it, so order is kept |
| A topic does not exist | Looks like an outage to the producer, so the whole outbox waits and the alert fires. Topics are created before the services start |
| Table growth | A daily job deletes rows published more than 3 days ago |

**Ordering.** Identity values are assigned before commit, so a lower `id` can become visible after a higher one. The publisher therefore searches for *unpublished* rows and never for "`id` greater than the last one sent", which would skip rows. Two changes to the same aggregate cannot be reordered, because the second waits for the first one's row lock before it inserts its outbox row. Sending must also be sequential per key, which is why only one publisher per service may be active.

## Consumer error handling

| Error | Example | Handling |
|---|---|---|
| Temporary | Database unavailable, deadlock, timeout | Retry after 1, 2, 4, 8 and 16 s, then dead letter topic |
| Permanent | Invalid JSON, unknown major version, impossible state | Dead letter topic immediately |
| Duplicate | `eventId` already recorded | Acknowledge and skip |
| Business rejection | Not enough stock | Not an error: publish the failure event |

**Retries block the partition on purpose.** Retry topics would let a later message for the same order overtake an earlier one. The total delay is about 31 seconds. The Notification Service does not wait for its mail server in the listener. It only stores the email, and a job sends it, so a slow mail server holds up nothing.

If `ReleaseInventory` still arrives before `ReserveInventory`, for example after a dead letter replay, Inventory stores a released reservation for that order. The late reserve finds it and is refused, so no stock is stranded. Payment does the same when `CancelPayment` arrives first.

**Dead letter topics** are named `<topic>.<consumer>.dlt`. The consumer is part of the name because each group fails independently, and a replay must reach only the group that failed. They keep messages for 14 days. Replaying is a manual operator action after the cause is fixed, and is safe because consumers deduplicate. See [operator recovery](#operator-recovery).

The implementation of all this is the library `services/platform-messaging`.

## Emails

The Notification Service stores one row per email, and a job sends what is due. The row is claimed and its next attempt scheduled before the email is sent, outside a transaction, as the Payment Service does with its provider.

- `UNIQUE (order_id, type)` prevents a second email when a service repeats an event with a new `eventId`.
- An email whose order is not known yet waits for `OrderCreated`.
- A failed attempt is repeated after 30 seconds, then 1 minute, 2 minutes and so on, up to 64 minutes. After 10 attempts, about 3 hours, the email is `FAILED`, an alert fires, and an administrator can send it again with `POST /admin/notifications/{id}/retry`.
- If the service stops after sending but before recording it, the customer gets the email twice. Recording it first could lose it instead. Both copies carry the same `Message-ID`, which some mail systems use to hide the second.

## Idempotency

| Operation | Key | Enforced by |
|---|---|---|
| Create order | `Idempotency-Key` header per customer | Primary key `(customer_id, key)`. The same key with a different body returns `422` |
| Reserve stock | Order ID | `UNIQUE (order_id)` on reservations |
| Initiate payment | Order ID | `UNIQUE (order_id)` on payments, plus the provider's idempotency key |
| Webhook | Provider event ID | Primary key `(provider, provider_event_id)` |
| Refund | Refund ID, chosen by the saga | Primary key, plus the provider's idempotency key |
| Email | Order ID and type | `UNIQUE (order_id, type)` |
| Any message | `eventId` per consumer | Primary key `(consumer, event_id)` |

Two simultaneous order requests with one key are settled by the database. The second insert waits for the first transaction, then finds the key and returns the original order.

## Operator recovery

Orders that need attention, dead letters, a silent provider and failed webhooks raise alerts. These tools are for administrators, and each action is written to the audit log of the service.

| Situation | Tool |
|---|---|
| Find orders that stopped | `GET /admin/orders?needsAttention=true` |
| A service did not answer, or a refund failed, and the cause is repaired | `POST /admin/orders/{id}/retry` sends the command of the current step again |
| Messages in a dead letter topic | `GET /admin/dead-letters/{service}` lists them, and `POST /admin/dead-letters/{service}/replay` processes up to 100 again |
| The provider rejects a refund, and the money was returned in its dashboard | `POST /admin/payments/{id}/refunds/{refundId}/record` with the provider's reference completes the refund |

A retried refund keeps its refund ID. Payment sends it to the provider under a new idempotency key only if the provider has reported the earlier attempt as failed. If the provider never answered, the key stays the same, because the first refund may exist after all.

A replay hands each message directly to the listener of the service that had failed. Sending it to the original topic again would also reach every other service. A message that fails again goes to the end of the dead letter topic. The offset of the consumer group `<service>.replay` marks what was dealt with. Kafka forgets that offset after 7 days without a replay; older letters then appear again, and replaying them changes nothing because of deduplication. Cart has no database, so its replays appear only in its log.

There is no tool yet for parked outbox messages and failed webhooks. Both need a correction in the database.
