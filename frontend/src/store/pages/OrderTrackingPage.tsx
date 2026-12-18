import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { orders } from '../../lib/api/endpoints';
import type { OrderDetail, OrderStatus } from '../../lib/api/types';
import { formatDateTime, formatMoney, humanize, orderStatusLabel } from '../../lib/format';
import { useDocumentTitle } from '../../lib/use-document-title';
import { CheckIcon } from '../../components/icons';
import { OrderStatusBadge } from '../../components/status';
import { useToast } from '../../components/toast';
import { Button, ButtonLink, Card, CardHeader, ErrorState, FormError, LoadingBlock, cx } from '../../components/ui';

/** Statuses from which the customer may still ask to cancel. */
export const CANCELLABLE: OrderStatus[] = ['PENDING', 'INVENTORY_RESERVED', 'PAYMENT_PENDING', 'CONFIRMED', 'PROCESSING'];
const SETTLING: OrderStatus[] = ['PENDING', 'INVENTORY_RESERVED', 'CANCELLATION_PENDING', 'REFUND_PENDING'];

const MILESTONES: { label: string; reached: OrderStatus[] }[] = [
  { label: 'Placed', reached: [] },
  { label: 'Paid', reached: ['CONFIRMED', 'PROCESSING', 'SHIPPED', 'DELIVERED'] },
  { label: 'Being prepared', reached: ['PROCESSING', 'SHIPPED', 'DELIVERED'] },
  { label: 'Shipped', reached: ['SHIPPED', 'DELIVERED'] },
  { label: 'Delivered', reached: ['DELIVERED'] },
];

export function OrderTrackingPage() {
  const { id = '' } = useParams();
  const order = useQuery({
    queryKey: ['order', id],
    queryFn: () => orders.get(id),
    // Keeps following an order while something is happening to it.
    refetchInterval: (query) => (query.state.data && SETTLING.includes(query.state.data.status) ? 2000 : 15000),
  });
  useDocumentTitle(order.data ? `Order ${order.data.orderNumber}` : 'Order');

  return (
    <div className="mx-auto max-w-4xl px-4 py-10 sm:px-6">
      <nav aria-label="Breadcrumb" className="mb-2 text-[13px] text-ink-muted">
        <Link to="/account/orders" className="hover:text-ink">
          Your orders
        </Link>
        <span className="mx-1.5 text-ink-faint">/</span>
        <span className="text-ink">{order.data?.orderNumber ?? 'Order'}</span>
      </nav>
      {order.isPending ? (
        <LoadingBlock label="Loading the order" rows={6} />
      ) : order.isError ? (
        <ErrorState error={order.error} onRetry={() => order.refetch()} />
      ) : (
        <OrderView order={order.data} />
      )}
    </div>
  );
}

function OrderView({ order }: { order: OrderDetail }) {
  const queryClient = useQueryClient();
  const toast = useToast();
  const [confirming, setConfirming] = useState(false);
  const cancel = useMutation({
    mutationFn: () => orders.cancel(order.id),
    onSuccess: (updated) => {
      queryClient.setQueryData(['order', order.id], updated);
      void queryClient.invalidateQueries({ queryKey: ['orders'] });
      setConfirming(false);
      toast.success('Cancellation requested.');
    },
  });
  const ended = ['CANCELLED', 'FAILED', 'REFUND_PENDING', 'REFUNDED', 'CANCELLATION_PENDING'].includes(order.status);

  return (
    <>
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="font-mono text-2xl font-semibold tracking-tight text-ink">{order.orderNumber}</h1>
          <p className="mt-1 text-sm text-ink-muted">Placed {formatDateTime(order.createdAt)}</p>
        </div>
        <div className="flex items-center gap-2">
          <OrderStatusBadge status={order.status} />
          {order.status === 'PAYMENT_PENDING' && (
            <ButtonLink to={`/orders/${order.id}/payment`} variant="primary" size="sm">
              Pay now
            </ButtonLink>
          )}
        </div>
      </div>

      {!ended && <Progress status={order.status} />}

      <div className="mt-8 grid gap-6 md:grid-cols-[1fr_300px]">
        <div className="space-y-6">
          <Card>
            <CardHeader title="Items" />
            <ul className="divide-y divide-line text-sm">
              {order.lines.map((line) => (
                <li key={line.sku} className="flex justify-between gap-4 px-5 py-3">
                  <div>
                    <p className="text-ink">{line.productName}</p>
                    <p className="text-[13px] text-ink-muted">
                      {line.variantName} · {line.quantity} × {formatMoney(line.unitPrice)}
                    </p>
                  </div>
                  <p className="tabular">{formatMoney(line.lineTotal)}</p>
                </li>
              ))}
            </ul>
            <div className="flex justify-between border-t border-line px-5 py-3 text-sm font-semibold">
              <span>Total</span>
              <span className="tabular">{formatMoney(order.total)}</span>
            </div>
          </Card>

          <Card>
            <CardHeader title="History" description="Every change to this order, newest first." />
            <ol aria-label="Order history" className="px-5 py-4">
              {[...order.history].reverse().map((entry, index) => (
                <li key={`${entry.status}-${entry.occurredAt}`} className="relative flex gap-4 pb-5 last:pb-0">
                  {index < order.history.length - 1 && <span className="absolute top-4 left-[5px] h-full w-px bg-line" aria-hidden="true" />}
                  <span className={cx('relative mt-1.5 size-[11px] shrink-0 rounded-full border-2', index === 0 ? 'border-accent bg-accent' : 'border-line-strong bg-surface')} />
                  <div>
                    <p className="text-sm font-medium text-ink">{orderStatusLabel(entry.status)}</p>
                    <p className="text-[13px] text-ink-muted">
                      {formatDateTime(entry.occurredAt)}
                      {entry.reason && <> · {humanize(entry.reason)}</>}
                    </p>
                  </div>
                </li>
              ))}
            </ol>
          </Card>
        </div>

        <div className="space-y-6">
          <Card>
            <CardHeader title="Delivery" />
            <div className="space-y-4 px-5 py-4 text-sm">
              <address className="not-italic text-ink">
                {order.shippingAddress.recipient}
                <br />
                {order.shippingAddress.line1}
                {order.shippingAddress.line2 && (
                  <>
                    <br />
                    {order.shippingAddress.line2}
                  </>
                )}
                <br />
                {order.shippingAddress.postalCode} {order.shippingAddress.city}
                {order.shippingAddress.region && `, ${order.shippingAddress.region}`}
                <br />
                {order.shippingAddress.countryCode}
              </address>
              {order.shipment ? (
                <div className="rounded-lg bg-subtle px-3 py-2.5">
                  <p className="text-[13px] text-ink-muted">{order.shipment.carrier}</p>
                  <p className="font-mono text-sm text-ink">{order.shipment.trackingNumber}</p>
                </div>
              ) : (
                <p className="text-[13px] text-ink-muted">Tracking details appear here when the order ships.</p>
              )}
              <p className="text-[13px] text-ink-muted">Updates go to {order.contactEmail}.</p>
            </div>
          </Card>

          {CANCELLABLE.includes(order.status) && (
            <Card className="p-5">
              <p className="text-sm font-medium text-ink">Changed your mind?</p>
              <p className="mt-1 text-[13px] text-ink-muted">
                You can cancel until the order ships. If you have paid, the money is returned automatically.
              </p>
              {cancel.isError && <div className="mt-3"><FormError error={cancel.error} /></div>}
              {confirming ? (
                <div className="mt-4 flex gap-2">
                  <Button variant="danger" size="sm" onClick={() => cancel.mutate()} loading={cancel.isPending}>
                    Yes, cancel order
                  </Button>
                  <Button variant="ghost" size="sm" onClick={() => setConfirming(false)}>
                    Keep it
                  </Button>
                </div>
              ) : (
                <Button className="mt-4" size="sm" variant="danger" onClick={() => setConfirming(true)}>
                  Cancel order
                </Button>
              )}
            </Card>
          )}
        </div>
      </div>
    </>
  );
}

function Progress({ status }: { status: OrderStatus }) {
  const reached = MILESTONES.map((milestone, index) => index === 0 || milestone.reached.includes(status));
  const current = reached.lastIndexOf(true);
  // The current step is still under way, except delivery, which is the end.
  const done = (index: number) => reached[index] && (index < current || status === 'DELIVERED');
  return (
    <ol className="mt-8 grid grid-cols-5 gap-2" aria-label="Order progress">
      {MILESTONES.map((milestone, index) => (
        <li key={milestone.label} aria-current={index === current ? 'step' : undefined}>
          <div className={cx('h-1 rounded-full', reached[index] ? 'bg-accent' : 'bg-line')} />
          <p className={cx('mt-2 flex items-center gap-1 text-[13px]', reached[index] ? 'text-ink' : 'text-ink-faint')}>
            {done(index) && <CheckIcon className="text-accent" width={13} height={13} />}
            {milestone.label}
          </p>
        </li>
      ))}
    </ol>
  );
}
