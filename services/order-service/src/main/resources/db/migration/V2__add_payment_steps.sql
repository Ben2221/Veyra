alter table order_sagas
    add column payment_id     uuid unique,
    add column refund_id      uuid,
    add column refund_reason  text check (refund_reason in ('ORDER_CANCELLED', 'STOCK_UNAVAILABLE', 'ADMIN_REQUEST')),
    add column pay_before     timestamptz;

alter table order_sagas drop constraint order_sagas_step_check;

-- Orders that were waiting for a payment which nobody had requested yet. The deadline job requests it now.
update order_sagas
   set step = 'INITIATING_PAYMENT', pay_before = coalesce(deadline_at, now()), deadline_at = now(), attempts = 0
 where step = 'AWAITING_PAYMENT';

alter table order_sagas
    add constraint order_sagas_step_check check (step in
        ('RESERVING', 'INITIATING_PAYMENT', 'AWAITING_PAYMENT', 'CLOSING_PAYMENT', 'COMMITTING', 'RELEASING',
         'REFUNDING', 'DONE')),
    add constraint order_sagas_refund_check check ((refund_id is null) = (refund_reason is null));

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
