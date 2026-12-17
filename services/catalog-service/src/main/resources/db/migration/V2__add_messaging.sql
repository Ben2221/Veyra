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

-- A copy of Inventory's stock, for display only. The version makes repeated and outdated events harmless.
create table availability_ref (
    warehouse_id   uuid not null,
    sku            text not null,
    available      integer not null,
    stock_version  bigint not null,
    updated_at     timestamptz not null default now(),
    primary key (warehouse_id, sku)
);
create index availability_ref_sku_idx on availability_ref (sku);
