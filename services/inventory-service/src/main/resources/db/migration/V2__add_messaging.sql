create table outbox_messages (
    id             bigint generated always as identity primary key,
    event_id       uuid not null unique,
    topic          text not null,
    partition_key  text not null,
    envelope       jsonb not null,
    traceparent    text,
    attempts       integer not null default 0,
    created_at     timestamptz not null default now(),
    published_at   timestamptz,
    parked_at      timestamptz
);
create index outbox_messages_waiting_idx on outbox_messages (id) where published_at is null;

create table processed_messages (
    consumer      text not null,
    event_id      uuid not null,
    processed_at  timestamptz not null default now(),
    primary key (consumer, event_id)
);
create index processed_messages_age_idx on processed_messages (processed_at);

-- Lets the expiry job continue the flow of the order. Null for reservations made before this migration.
alter table reservations add column correlation_id uuid;

-- Announces the stock that existed before this service sent events, so that Catalog learns of it.
with item as (
    select *, gen_random_uuid() as event_id from stock_items
)
insert into outbox_messages (event_id, topic, partition_key, envelope)
select event_id, 'veyra.inventory.stock.events', sku, jsonb_build_object(
    'eventId', event_id, 'eventType', 'StockLevelChanged', 'eventVersion', 1, 'aggregateId', id,
    'occurredAt', to_char(now() at time zone 'utc', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
    'correlationId', gen_random_uuid(), 'causationId', null,
    'payload', jsonb_build_object('stockItemId', id, 'sku', sku, 'warehouseId', warehouse_id, 'onHand', on_hand,
        'reserved', reserved, 'available', on_hand - reserved, 'stockVersion', version))
from item;
