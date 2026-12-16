create table categories (
    id          uuid primary key,
    name        text not null,
    slug        text not null unique check (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    created_at  timestamptz not null,
    updated_at  timestamptz not null,
    version     bigint not null
);

create table products (
    id               uuid primary key,
    category_id      uuid not null references categories (id),
    name             text not null,
    description      text not null,
    status           text not null check (status in ('DRAFT', 'ACTIVE', 'ARCHIVED')),
    currency         text not null check (currency ~ '^[A-Z]{3}$'),
    -- Lowest variant price, kept by the application so that lists can sort and filter by an index.
    from_price_minor bigint not null check (from_price_minor >= 0),
    created_at       timestamptz not null,
    updated_at       timestamptz not null,
    version          bigint not null,
    search_vector    tsvector not null generated always as (
        setweight(to_tsvector('english', name), 'A') || setweight(to_tsvector('english', description), 'B')
    ) stored
);
create index products_category_idx on products (category_id, status);
create index products_newest_idx on products (status, created_at desc, id);
create index products_price_idx on products (status, from_price_minor, id);
create index products_search_idx on products using gin (search_vector);

create table product_variants (
    id           uuid primary key,
    product_id   uuid not null references products (id),
    sku          text not null unique check (sku ~ '^[A-Z0-9]+(-[A-Z0-9]+)*$'),
    name         text not null,
    price_minor  bigint not null check (price_minor >= 0),
    position     integer not null
);
create index product_variants_product_idx on product_variants (product_id);

create table product_images (
    product_id  uuid not null references products (id),
    position    integer not null,
    url         text not null,
    alt_text    text not null,
    primary key (product_id, position)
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
