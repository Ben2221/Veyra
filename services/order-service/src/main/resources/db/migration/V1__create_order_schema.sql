create sequence order_number_seq start with 100001;

create table orders (
    id             uuid primary key,
    order_number   text not null unique,
    customer_id    uuid not null,
    cart_id        uuid not null,
    contact_email  text not null,
    recipient      text not null,
    line1          text not null,
    line2          text,
    city           text not null,
    region         text,
    postal_code    text not null,
    country_code   text not null check (country_code ~ '^[A-Z]{2}$'),
    status         text not null check (status in
        ('PENDING', 'INVENTORY_RESERVED', 'PAYMENT_PENDING', 'CONFIRMED', 'PROCESSING', 'SHIPPED', 'DELIVERED',
         'CANCELLATION_PENDING', 'CANCELLED', 'FAILED', 'REFUND_PENDING', 'REFUNDED')),
    total_minor    bigint not null check (total_minor >= 0),
    currency       text not null check (currency ~ '^[A-Z]{3}$'),
    created_at     timestamptz not null,
    updated_at     timestamptz not null,
    version        bigint not null
);
create index orders_customer_idx on orders (customer_id, created_at desc, id);
create index orders_status_idx on orders (status, created_at desc, id);

-- Names and prices are copies. A later catalogue change must not rewrite past orders.
create table order_lines (
    id                uuid primary key,
    order_id          uuid not null references orders (id),
    position          integer not null,
    sku               text not null,
    product_name      text not null,
    variant_name      text not null,
    unit_price_minor  bigint not null check (unit_price_minor >= 0),
    quantity          integer not null check (quantity > 0),
    unique (order_id, sku)
);

-- Append-only.
create table order_status_history (
    id                  uuid primary key,
    order_id            uuid not null references orders (id),
    from_status         text,
    to_status           text not null,
    reason              text not null,
    -- Null if an API request or a deadline caused the change.
    caused_by_event_id  uuid,
    occurred_at         timestamptz not null
);
create index order_status_history_order_idx on order_status_history (order_id, occurred_at);

-- The steps of payment and fulfillment are added in the phases that implement them.
create table order_sagas (
    order_id         uuid primary key references orders (id),
    step             text not null check (step in ('RESERVING', 'AWAITING_PAYMENT', 'RELEASING', 'DONE')),
    reservation_id   uuid,
    warehouse_id     uuid,
    correlation_id   uuid not null,
    deadline_at      timestamptz,
    attempts         integer not null,
    needs_attention  boolean not null,
    version          bigint not null,
    check (step <> 'DONE' or deadline_at is null)
);
create index order_sagas_deadline_idx on order_sagas (deadline_at) where deadline_at is not null;
create index order_sagas_attention_idx on order_sagas (order_id) where needs_attention;

create table idempotency_keys (
    customer_id   uuid not null,
    key           uuid not null,
    request_hash  text not null,
    -- Checked at commit, because the key is claimed before the order is written.
    order_id      uuid not null references orders (id) deferrable initially deferred,
    created_at    timestamptz not null default now(),
    primary key (customer_id, key)
);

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
