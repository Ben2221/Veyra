-- One row per order. Any column can be filled first, because the events of different topics arrive
-- in any order. A value that is known never changes.
create table order_facts (
    order_id        uuid primary key,
    currency        text,
    total_minor     bigint,
    placed_at       timestamptz,
    paid_at         timestamptz,
    paid_minor      bigint,
    confirmed_at    timestamptz,
    cancelled_at    timestamptz,
    failed_at       timestamptz,
    failure_reason  text,
    warehouse_id    uuid,
    started_at      timestamptz,
    shipped_at      timestamptz,
    delivered_at    timestamptz,
    refunded_at     timestamptz,
    refunded_minor  bigint
);
create index order_facts_placed_idx on order_facts (placed_at);
create index order_facts_paid_idx on order_facts (paid_at) where paid_at is not null;
create index order_facts_refunded_idx on order_facts (refunded_at) where refunded_at is not null;
create index order_facts_shipped_idx on order_facts (warehouse_id, shipped_at) where shipped_at is not null;

create table order_line_facts (
    order_id          uuid not null references order_facts (order_id),
    sku               text not null,
    product_name      text not null,
    quantity          integer not null,
    unit_price_minor  bigint not null,
    primary key (order_id, sku)
);

create table shortages (
    order_id     uuid not null,
    sku          text not null,
    occurred_at  timestamptz not null,
    primary key (order_id, sku)
);
create index shortages_time_idx on shortages (occurred_at);

-- Copies of the current state of other services. The version makes an outdated event harmless.
create table stock_levels (
    warehouse_id  uuid not null,
    sku           text not null,
    on_hand       integer not null,
    reserved      integer not null,
    version       bigint not null,
    primary key (warehouse_id, sku)
);
create index stock_levels_sku_idx on stock_levels (sku);

create table warehouse_ref (
    id              uuid primary key,
    code            text not null,
    name            text not null,
    active          boolean not null,
    daily_capacity  integer not null,
    open_orders     integer not null,
    version         bigint not null
);

create table product_ref (
    sku         text primary key,
    product_id  uuid not null,
    name        text not null,
    status      text not null,
    version     bigint not null
);

create table audit_log (
    id             uuid primary key,
    actor_id       uuid,
    action         text not null,
    target_id      uuid,
    details        jsonb not null,
    correlation_id text,
    occurred_at    timestamptz not null default now()
);
create index audit_log_target_idx on audit_log (target_id, occurred_at desc);
