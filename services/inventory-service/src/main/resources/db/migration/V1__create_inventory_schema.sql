-- A copy of Fulfillment's warehouses, for allocation. A lower priority number is preferred.
create table warehouses_ref (
    id              uuid primary key,
    code            text not null unique,
    name            text not null,
    active          boolean not null,
    priority        integer not null check (priority >= 0),
    daily_capacity  integer not null check (daily_capacity >= 0),
    open_orders     integer not null check (open_orders >= 0),
    version         bigint not null,
    updated_at      timestamptz not null default now()
);

create table stock_items (
    id            uuid primary key,
    warehouse_id  uuid not null references warehouses_ref (id),
    sku           text not null check (sku ~ '^[A-Z0-9]+(-[A-Z0-9]+)*$'),
    on_hand       integer not null check (on_hand >= 0),
    reserved      integer not null check (reserved >= 0),
    version       bigint not null,
    created_at    timestamptz not null default now(),
    updated_at    timestamptz not null default now(),
    unique (warehouse_id, sku),
    -- The last guard against overselling, whatever the application does.
    constraint stock_items_not_oversold check (reserved <= on_hand)
);
create index stock_items_sku_idx on stock_items (sku);

-- Append-only. The deltas of an item add up to its current quantities.
create table stock_movements (
    id              uuid primary key,
    stock_item_id   uuid not null references stock_items (id),
    type            text not null check (type in
        ('ADJUSTMENT', 'TRANSFER_OUT', 'TRANSFER_IN', 'RESERVED', 'RELEASED', 'EXPIRED', 'FULFILLED')),
    on_hand_delta   integer not null,
    reserved_delta  integer not null,
    -- The adjustment, transfer or reservation that caused the movement.
    reference_id    uuid not null,
    actor_id        uuid,
    reason          text,
    occurred_at     timestamptz not null default now()
);
create index stock_movements_item_idx on stock_movements (stock_item_id, occurred_at);
create unique index stock_movements_adjustment_idx on stock_movements (reference_id) where type = 'ADJUSTMENT';

create table stock_transfers (
    id                   uuid primary key,
    sku                  text not null,
    source_warehouse_id  uuid not null references warehouses_ref (id),
    target_warehouse_id  uuid not null references warehouses_ref (id),
    quantity             integer not null check (quantity > 0),
    status               text not null check (status in ('IN_TRANSIT', 'RECEIVED')),
    dispatched_at        timestamptz not null default now(),
    received_at          timestamptz,
    check (source_warehouse_id <> target_warehouse_id),
    check ((status = 'RECEIVED') = (received_at is not null))
);
create index stock_transfers_status_idx on stock_transfers (status, dispatched_at desc);

create table reservations (
    id            uuid primary key,
    order_id      uuid not null unique,
    warehouse_id  uuid references warehouses_ref (id),
    status        text not null check (status in ('HELD', 'COMMITTED', 'EXPIRED', 'RELEASED', 'FULFILLED')),
    expires_at    timestamptz,
    created_at    timestamptz not null default now(),
    updated_at    timestamptz not null default now(),
    -- Only an order released before it was reserved has no warehouse.
    check (status = 'RELEASED' or (warehouse_id is not null and expires_at is not null))
);
create index reservations_expiry_idx on reservations (expires_at) where status = 'HELD';

create table reservation_lines (
    reservation_id  uuid not null references reservations (id),
    sku             text not null,
    quantity        integer not null check (quantity > 0),
    primary key (reservation_id, sku)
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
