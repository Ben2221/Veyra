# Inventory concurrency

**Status:** implemented in `services/inventory-service`. The Order Service reserves and releases stock through Kafka. `CommitReservation` is handled but not sent before Phase 5, and nothing triggers `FULFILLED` before Phase 6.

## The race

```text
Stock: 1 unit
Customer A reads available = 1
Customer B reads available = 1
A writes reserved = 1
B writes reserved = 1     both succeed, one unit is sold twice
```

The check and the write must be a single step.

## The solution

```sql
UPDATE stock_items
   SET on_hand    = on_hand + :onHandDelta,
       reserved   = reserved + :reservedDelta,
       version    = version + 1,
       updated_at = now()
 WHERE warehouse_id = :warehouseId
   AND sku = :sku
   AND on_hand + :onHandDelta >= reserved + :reservedDelta
   AND reserved + :reservedDelta >= 0;
```

For a reservation, `onHandDelta` is 0 and the condition means "at least this many units are available". Adjustments, transfers, releases and shipments use the same statement with other deltas, so one condition protects every path. It is the only statement that changes stock (`StockLedger`), and it also writes the movement and the `StockLevelChanged` event.

One row updated means the stock is held. Zero rows means there was not enough.

This is safe at `READ COMMITTED`. The first `UPDATE` locks the row, and a second one waits. When the first commits, PostgreSQL re-evaluates the waiting statement's `WHERE` clause against the *new* version of the row. The second customer is therefore checked against the true remaining stock.

Three check constraints remain as a final guard, even against a bug or a manual change:

```sql
CHECK (on_hand >= 0)
CHECK (reserved >= 0)
CHECK (reserved <= on_hand)
```

## Alternatives

| Approach | Correct | Why it was not chosen |
|---|---|---|
| Optimistic locking (`@Version`) | Yes | With 100 buyers for one row, most attempts conflict and must retry. Worst exactly when demand is highest |
| `SELECT ... FOR UPDATE` | Yes | Takes the same lock, but holds it for an extra round trip |
| `SERIALIZABLE` | Yes | Fails with serialization errors under contention, so needs retries too |
| Redis counter | No | Redis and PostgreSQL cannot commit together. A crash between them loses or invents stock |

## Orders with several lines

All lines are reserved or none are, and the same SKU given twice counts as one line. Lines are always processed in SKU order. Without a fixed order, one transaction could lock A and wait for B while another locks B and waits for A.

## Choosing a warehouse

1. Read the active warehouses whose stock covers every line. This read takes no locks, so it is only a hint.
2. Rank them by remaining daily capacity, then by priority.
3. For each candidate, create a savepoint and run the conditional updates. If any line fails, roll back to the savepoint, which also releases its locks, and try the next.
4. If no candidate succeeds, reply `InventoryReservationFailed`.

A warehouse over its daily capacity is ranked last, not excluded: a late parcel is better than a refused order. A lower priority number is preferred.

Ranking sits behind an `AllocationStrategy` interface, so distance or shipping cost can be added later.

**Known limit:** one order ships from one warehouse. If two warehouses together could fill an order but neither can alone, it is rejected. Splitting orders would require several shipments per order throughout the lifecycle.

## Reservation states

```mermaid
stateDiagram-v2
    [*] --> HELD: ReserveInventory
    [*] --> RELEASED: ReleaseInventory arrived first
    HELD --> COMMITTED: CommitReservation
    HELD --> EXPIRED: 30 minutes passed
    HELD --> RELEASED: ReleaseInventory
    EXPIRED --> COMMITTED: paid late, stock still available
    EXPIRED --> RELEASED: ReleaseInventory
    COMMITTED --> RELEASED: cancelled before shipment
    COMMITTED --> FULFILLED: ShipmentCreated
```

| Transition | `on_hand` | `reserved` |
|---|---|---|
| To `HELD` | no change | + quantity |
| `HELD` to `COMMITTED` | no change | no change |
| `HELD` or `COMMITTED` to `RELEASED`, `HELD` to `EXPIRED` | no change | − quantity |
| `EXPIRED` to `COMMITTED` | no change | + quantity |
| `EXPIRED` to `RELEASED` | no change | no change |
| To `FULFILLED` | − quantity | − quantity |

Each transition first locks the reservation row and checks its state, so expiry and commit cannot both act on the same reservation.

Before the first reservation there is no row to lock. Two copies of one command, or a reserve and a release, could then both find nothing. Every operation that starts from an order ID therefore first takes a PostgreSQL advisory lock on that ID, which ends with the transaction. The lock order is always: order ID, reservation, stock rows by SKU.

The expiry job selects overdue rows with `FOR UPDATE SKIP LOCKED`, one reservation per transaction, and can run on several instances.

## Throughput limit

Reservations for one SKU at one warehouse run one after another. At an assumed 2 to 5 ms per transaction, that is roughly 200 to 500 per second for a single item, while different items run in parallel. Phase 8 load tests will replace this estimate with a measurement. If one item ever needs more, its stock can be split across several rows.

Commands arrive through Kafka, so the number of partitions also limits how many reservations run at once: at most 6, and 3 per instance.

## Required test

`ReservationConcurrencyIT` runs against real PostgreSQL in Testcontainers. 40 database connections compete at once, and the remaining threads wait for one:

- Stock of 10. 100 threads, released together by a latch, each reserve one unit for a different order.
- Exactly 10 succeed and 90 fail. `reserved = 10`, `on_hand = 10`.
- The movement ledger matches the quantities.

The test calls the reservation service directly, so that Kafka's partitions do not limit the concurrency.

Further cases:

- The same order submitted by many threads produces one reservation.
- Orders for (A, B) and (B, A) at the same time finish without deadlock.
- Expiry racing with commit leaves consistent quantities.
- A release racing with the reserve of the same order leaves no stock held.
- 100 buyers and two warehouses with 6 and 4 units: exactly 10 succeed, so a buyer who loses at one warehouse falls back to the other.
- A naive read-then-write version, against the same 10 units, sells to all 20 of its buyers. This shows that the bug is real and that counting successes detects it.

After every test, the sum of all movements is compared with every stock row in the database.

In CI on 2026-12-17, against PostgreSQL 17.12, 100 buyers for 10 units gave exactly 10 reservations and 90 refusals, with `on_hand = 10` and `reserved = 10`. All other cases above passed as well. This proves correctness, not speed: throughput has not been measured.
