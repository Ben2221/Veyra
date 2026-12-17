-- Development data, with the IDs that Inventory's seed uses. Loaded only when spring.flyway.locations
-- includes db/seed. Only warehouses added now are announced, so running the script again is harmless.
with added as (
    insert into warehouses (id, code, name, line1, city, region, postal_code, country_code, active, priority,
                            daily_capacity, open_orders, version, event_version) values
        ('0197a1c0-0000-7000-8000-00000000e001', 'EAST-1', 'East Fulfillment Centre', '1 Example Street',
         'Newark', 'NJ', '07102', 'US', true, 1, 500, 0, 0, 1),
        ('0197a1c0-0000-7000-8000-00000000e002', 'WEST-1', 'West Fulfillment Centre', '2 Example Street',
         'Reno', 'NV', '89501', 'US', true, 2, 300, 0, 0, 1)
    on conflict do nothing
    returning *, gen_random_uuid() as event_id
)
insert into outbox_messages (event_id, topic, partition_key, envelope)
select event_id, 'veyra.fulfillment.warehouse.events', id, jsonb_build_object(
    'eventId', event_id, 'eventType', 'WarehouseUpdated', 'eventVersion', 1, 'aggregateId', id,
    'occurredAt', to_char(now() at time zone 'utc', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
    'correlationId', gen_random_uuid(), 'causationId', null,
    'payload', jsonb_build_object('warehouseId', id, 'code', code, 'name', name, 'active', active,
        'priority', priority, 'dailyCapacity', daily_capacity, 'openOrders', open_orders, 'version', event_version))
from added;
