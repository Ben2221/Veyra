-- Development data for the SKUs in Catalog's seed. Loaded only when spring.flyway.locations includes db/seed.
insert into warehouses_ref (id, code, name, active, priority, daily_capacity, open_orders, version) values
    ('0197a1c0-0000-7000-8000-00000000e001', 'EAST-1', 'East Fulfillment Centre', true, 1, 500, 0, 0),
    ('0197a1c0-0000-7000-8000-00000000e002', 'WEST-1', 'West Fulfillment Centre', true, 2, 300, 0, 0)
on conflict do nothing;

with seed as (
    select md5(warehouse_id::text || sku)::uuid as item_id, warehouse_id, sku, on_hand
    from (values
        ('MUG-STONE-BLACK', 120, 80), ('MUG-STONE-SAND', 90, 60), ('COFFEE-POUROVER', 40, 25),
        ('BOARD-WALNUT-M', 35, 20), ('BOARD-WALNUT-L', 15, 10), ('STAND-ALU-SILVER', 60, 40),
        ('STAND-ALU-BLACK', 55, 45), ('DESKMAT-WOOL-M', 70, 50), ('DESKMAT-WOOL-L', 30, 30),
        ('LAMP-TASK', 10, 4), ('NOTEBOOK-A5-DOT', 300, 200), ('BAG-WEEKENDER-OLIVE', 12, 8),
        ('BAG-WEEKENDER-NAVY', 14, 6), ('CUBES-SET-3', 80, 60), ('BOTTLE-500', 150, 100),
        ('BOTTLE-750', 110, 90), ('DUVET-LINEN-QUEEN', 18, 12), ('DUVET-LINEN-KING', 10, 9),
        ('BLANKET-WAFFLE', 45, 35)
    ) as stock (sku, east, west)
    cross join lateral (values
        ('0197a1c0-0000-7000-8000-00000000e001'::uuid, east),
        ('0197a1c0-0000-7000-8000-00000000e002'::uuid, west)
    ) as placed (warehouse_id, on_hand)
), items as (
    insert into stock_items (id, warehouse_id, sku, on_hand, reserved, version)
    select item_id, warehouse_id, sku, on_hand, 0, 0 from seed
    on conflict do nothing
    returning id, warehouse_id, sku, on_hand, gen_random_uuid() as event_id
), announced as (
    insert into outbox_messages (event_id, topic, partition_key, envelope)
    select event_id, 'veyra.inventory.stock.events', sku, jsonb_build_object(
        'eventId', event_id, 'eventType', 'StockLevelChanged', 'eventVersion', 1, 'aggregateId', id,
        'occurredAt', to_char(now() at time zone 'utc', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
        'correlationId', gen_random_uuid(), 'causationId', null,
        'payload', jsonb_build_object('stockItemId', id, 'sku', sku, 'warehouseId', warehouse_id, 'onHand', on_hand,
            'reserved', 0, 'available', on_hand, 'stockVersion', 0))
    from items
)
-- Only items added now get a movement and an event, so running the script again keeps the ledger correct.
insert into stock_movements (id, stock_item_id, type, on_hand_delta, reserved_delta, reference_id, reason)
select gen_random_uuid(), id, 'ADJUSTMENT', on_hand, 0, id, 'RECEIVED' from items;
