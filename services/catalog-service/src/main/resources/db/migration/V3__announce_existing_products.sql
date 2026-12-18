-- The Analytics Service needs the names of products that were created before it existed, and whose
-- events Kafka no longer has.
insert into outbox_messages (event_id, topic, partition_key, envelope)
select p.event_id, 'veyra.catalog.events', p.id, jsonb_build_object(
    'eventId', p.event_id, 'eventType', 'ProductUpdated', 'eventVersion', 1, 'aggregateId', p.id,
    'occurredAt', to_char(now() at time zone 'utc', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
    'correlationId', gen_random_uuid(), 'causationId', null,
    'payload', jsonb_build_object('productId', p.id, 'name', p.name, 'categoryId', p.category_id, 'status', p.status,
        'version', p.version, 'variants', (
            select jsonb_agg(jsonb_build_object('variantId', v.id, 'sku', v.sku, 'price',
                       jsonb_build_object('amountMinor', v.price_minor, 'currency', p.currency)) order by v.position)
            from product_variants v where v.product_id = p.id)))
from (select *, gen_random_uuid() as event_id from products) as p
where exists (select 1 from product_variants v where v.product_id = p.id);
