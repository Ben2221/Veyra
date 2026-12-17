# ADR 0013: Analytics stores facts, not totals

- **Status:** Accepted
- **Date:** 2026-12-17

## Context

Analytics builds its reports from the events of other services. Those events arrive at least once, and events of different topics arrive in any order. A shipment can be known before its order. Reports need combinations that no single event contains, such as the time from confirmation to shipment, or the revenue per product of paid orders.

## Decision

Analytics keeps one row per order, with the time and amount of each step in a column of its own. An event fills its columns if they are empty. Reports are SQL queries over these rows. Stock, warehouses and products are copies of the current state with a version, and an older version is ignored.

Every write therefore has the same result whenever and however often it happens. Analytics needs no deduplication table, and no event has to wait for another.

## Alternatives

- **Totals that each event increases, such as revenue per day:** faster to read. But every event must then be counted exactly once, a refund must find the day and products of its order, and an error in the past can be corrected only by rebuilding everything.
- **Queries against the databases of the other services:** forbidden by the ownership of data, and expensive reports would slow down the shop.
- **A separate analytical database:** useful for hundreds of millions of rows. Another system to operate, without a need today.

## Consequences

- A report reads all orders of its range. Indexes on the times and a limit of 366 days bound the work. If this becomes too slow, daily totals can be derived from the facts.
- Kafka keeps events for 7 days, so the tables cannot be rebuilt from it later. They need a backup like any other data.
- Orders from before Analytics existed are missing from reports. Products are not, because Catalog announces them again.
- Analytics stores no personal data.
