alter table orders
    add column carrier          text,
    add column tracking_number  text,
    add constraint orders_shipment_check check ((carrier is null) = (tracking_number is null));

alter table order_sagas drop constraint order_sagas_step_check;

-- Orders that were confirmed before anything could be shipped. The deadline job requests it now.
update order_sagas s
   set step = 'FULFILLING', deadline_at = now(), attempts = 0
  from orders o
 where o.id = s.order_id and o.status = 'CONFIRMED';

alter table order_sagas
    add constraint order_sagas_step_check check (step in
        ('RESERVING', 'INITIATING_PAYMENT', 'AWAITING_PAYMENT', 'CLOSING_PAYMENT', 'COMMITTING', 'FULFILLING',
         'CANCELLING_FULFILLMENT', 'RELEASING', 'REFUNDING', 'DONE'));
