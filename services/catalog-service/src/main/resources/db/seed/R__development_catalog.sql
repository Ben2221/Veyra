-- Development data. Loaded only when spring.flyway.locations includes db/seed.
insert into categories (id, name, slug, created_at, updated_at, version) values
    ('0197a1c0-0000-7000-8000-00000000c001', 'Kitchen',  'kitchen',  now(), now(), 0),
    ('0197a1c0-0000-7000-8000-00000000c002', 'Workspace', 'workspace', now(), now(), 0),
    ('0197a1c0-0000-7000-8000-00000000c003', 'Travel',   'travel',   now(), now(), 0),
    ('0197a1c0-0000-7000-8000-00000000c004', 'Bedroom',  'bedroom',  now(), now(), 0)
on conflict do nothing;

insert into products (id, category_id, name, description, status, currency, from_price_minor, created_at, updated_at, version)
select ('0197a1c0-0000-7000-8000-00000000a0' || number)::uuid, ('0197a1c0-0000-7000-8000-00000000c00' || category)::uuid,
       name, description, 'ACTIVE', 'USD', price, now() - (number::int * interval '1 day'), now(), 0
from (values
    ('01', '1', 'Stoneware Mug',        'Hand-glazed mug with a comfortable handle. Holds 350 ml and is dishwasher safe.', 1800),
    ('02', '1', 'Pour-Over Coffee Set', 'Glass carafe and reusable steel filter for two cups of clean, bright coffee.', 4200),
    ('03', '1', 'Walnut Cutting Board', 'End-grain walnut board with a juice groove and non-slip feet.', 7800),
    ('04', '2', 'Aluminium Laptop Stand', 'Raises a laptop to eye level and folds flat. Fits screens from 11 to 16 inches.', 5900),
    ('05', '2', 'Wool Desk Mat',        'Merino felt mat that protects the desk and quietens a keyboard.', 3900),
    ('06', '2', 'Dimmable Task Lamp',   'LED lamp with adjustable arm, three colour temperatures and a USB-C port.', 8900),
    ('07', '2', 'Dotted Notebook',      'A5 notebook with 192 numbered pages of 100 gsm paper that lies flat.', 1600),
    ('08', '3', 'Canvas Weekender',     'Waxed canvas bag with a separate shoe compartment. Fits most overhead lockers.', 14900),
    ('09', '3', 'Packing Cube Set',     'Three ripstop nylon cubes that keep clothes compressed and in order.', 3400),
    ('10', '3', 'Insulated Bottle',     'Double-walled steel bottle. Keeps drinks cold for 24 hours or hot for 12.', 2900),
    ('11', '4', 'Linen Duvet Cover',    'Stonewashed European linen that softens with every wash.', 16900),
    ('12', '4', 'Cotton Waffle Blanket', 'Breathable woven blanket for warm nights or extra layering.', 8400)
) as seed (number, category, name, description, price)
on conflict do nothing;

insert into product_variants (id, product_id, sku, name, price_minor, position)
select ('0197a1c0-0000-7000-8000-0000000b' || number || '0' || position)::uuid,
       ('0197a1c0-0000-7000-8000-00000000a0' || number)::uuid, sku, name, price, position
from (values
    ('01', 0, 'MUG-STONE-BLACK', 'Black',     1800), ('01', 1, 'MUG-STONE-SAND', 'Sand', 1800),
    ('02', 0, 'COFFEE-POUROVER', 'Standard',  4200),
    ('03', 0, 'BOARD-WALNUT-M',  'Medium',    7800), ('03', 1, 'BOARD-WALNUT-L', 'Large', 9800),
    ('04', 0, 'STAND-ALU-SILVER', 'Silver',   5900), ('04', 1, 'STAND-ALU-BLACK', 'Black', 5900),
    ('05', 0, 'DESKMAT-WOOL-M',  'Medium',    3900), ('05', 1, 'DESKMAT-WOOL-L', 'Large', 4900),
    ('06', 0, 'LAMP-TASK',       'Standard',  8900),
    ('07', 0, 'NOTEBOOK-A5-DOT', 'A5 dotted', 1600),
    ('08', 0, 'BAG-WEEKENDER-OLIVE', 'Olive', 14900), ('08', 1, 'BAG-WEEKENDER-NAVY', 'Navy', 14900),
    ('09', 0, 'CUBES-SET-3',     'Set of 3',  3400),
    ('10', 0, 'BOTTLE-500',      '500 ml',    2900), ('10', 1, 'BOTTLE-750', '750 ml', 3400),
    ('11', 0, 'DUVET-LINEN-QUEEN', 'Queen',   16900), ('11', 1, 'DUVET-LINEN-KING', 'King', 18900),
    ('12', 0, 'BLANKET-WAFFLE',  'Standard',  8400)
) as seed (number, position, sku, name, price)
on conflict do nothing;

-- Pictures served by the frontend from frontend/public/images/products.
insert into product_images (product_id, position, url, alt_text)
select ('0197a1c0-0000-7000-8000-00000000a0' || number)::uuid, 0, '/images/products/' || file || '.svg', alt
from (values
    ('01', 'stoneware-mug',    'Black stoneware mug'),
    ('02', 'pour-over-set',    'Glass pour-over carafe with steel filter'),
    ('03', 'walnut-board',     'End-grain walnut cutting board'),
    ('04', 'laptop-stand',     'Aluminium laptop stand with laptop'),
    ('05', 'wool-desk-mat',    'Grey merino felt desk mat with keyboard and mouse'),
    ('06', 'task-lamp',        'Dimmable task lamp with adjustable arm'),
    ('07', 'dotted-notebook',  'Dark green A5 dotted notebook'),
    ('08', 'canvas-weekender', 'Olive waxed canvas weekender bag'),
    ('09', 'packing-cubes',    'Three blue ripstop packing cubes'),
    ('10', 'insulated-bottle', 'Green double-walled steel bottle'),
    ('11', 'linen-duvet',      'Stack of stonewashed linen duvet covers'),
    ('12', 'waffle-blanket',   'Terracotta cotton waffle blanket, folded')
) as seed (number, file, alt)
on conflict do nothing;

-- Tells other services about products that were never announced.
insert into outbox_messages (event_id, topic, partition_key, envelope)
select p.event_id, 'veyra.catalog.events', p.id, jsonb_build_object(
    'eventId', p.event_id, 'eventType', 'ProductCreated', 'eventVersion', 1, 'aggregateId', p.id,
    'occurredAt', to_char(now() at time zone 'utc', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
    'correlationId', gen_random_uuid(), 'causationId', null,
    'payload', jsonb_build_object('productId', p.id, 'name', p.name, 'categoryId', p.category_id, 'status', p.status,
        'version', p.version, 'variants', (
            select jsonb_agg(jsonb_build_object('variantId', v.id, 'sku', v.sku, 'price',
                       jsonb_build_object('amountMinor', v.price_minor, 'currency', p.currency)) order by v.position)
            from product_variants v where v.product_id = p.id)))
from (select *, gen_random_uuid() as event_id from products) as p
where exists (select 1 from product_variants v where v.product_id = p.id)
  and not exists (select 1 from outbox_messages m where m.partition_key = p.id::text);
