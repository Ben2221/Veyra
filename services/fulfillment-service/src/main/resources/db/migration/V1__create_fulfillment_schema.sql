create table warehouses (
    id              uuid primary key,
    code            text not null unique check (code ~ '^[A-Z0-9]+(-[A-Z0-9]+)*$'),
    name            text not null,
    line1           text not null,
    line2           text,
    city            text not null,
    region          text,
    postal_code     text not null,
    country_code    text not null check (country_code ~ '^[A-Z]{2}$'),
    active          boolean not null,
    -- A lower number is preferred.
    priority        integer not null check (priority >= 0),
    daily_capacity  integer not null check (daily_capacity >= 0),
    -- As last announced. fulfillment_orders is the truth.
    open_orders     integer not null check (open_orders >= 0),
    -- Counts changes by people.
    version         bigint not null,
    -- Counts every announced state, so that consumers can ignore an outdated one.
    event_version   bigint not null,
    created_at      timestamptz not null default now(),
    updated_at      timestamptz not null default now()
);

create table fulfillment_orders (
    id              uuid primary key,
    order_id        uuid not null unique,
    order_number    text,
    warehouse_id    uuid references warehouses (id),
    status          text not null check (status in
        ('ASSIGNED', 'PICKING', 'PACKED', 'SHIPPED', 'DELIVERED', 'CANCELLED')),
    recipient       text,
    line1           text,
    line2           text,
    city            text,
    region          text,
    postal_code     text,
    country_code    text,
    correlation_id  uuid not null,
    created_at      timestamptz not null default now(),
    updated_at      timestamptz not null default now(),
    started_at      timestamptz,
    packed_at       timestamptz,
    -- Only an order that was cancelled before its request arrived has no details.
    check (status = 'CANCELLED' or (order_number is not null and warehouse_id is not null and recipient is not null
        and line1 is not null and city is not null and postal_code is not null and country_code is not null))
);
create index fulfillment_orders_queue_idx on fulfillment_orders (warehouse_id, status, created_at, id);
create index fulfillment_orders_open_idx on fulfillment_orders (warehouse_id)
    where status in ('ASSIGNED', 'PICKING', 'PACKED');

create table fulfillment_lines (
    fulfillment_order_id  uuid not null references fulfillment_orders (id),
    sku                   text not null,
    quantity              integer not null check (quantity > 0),
    primary key (fulfillment_order_id, sku)
);

create table shipments (
    id                    uuid primary key,
    fulfillment_order_id  uuid not null unique references fulfillment_orders (id),
    carrier               text not null,
    tracking_number       text not null,
    shipped_at            timestamptz not null default now(),
    delivered_at          timestamptz,
    unique (carrier, tracking_number)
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
