import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { admin } from '../../lib/api/endpoints';
import type { AdminOrderDetail } from '../../lib/api/types';
import { formatDateTime, formatMoney, humanize, orderStatusLabel } from '../../lib/format';
import { useDocumentTitle } from '../../lib/use-document-title';
import { AlertIcon, RefreshIcon } from '../../components/icons';
import { FulfillmentStatusBadge, NotificationStatusBadge, OrderStatusBadge } from '../../components/status';
import { useToast } from '../../components/toast';
import {
  Alert,
  Badge,
  Button,
  Card,
  CardHeader,
  DescriptionList,
  ErrorState,
  Field,
  FormError,
  Input,
  LoadingBlock,
  Mono,
  PageHeader,
  ShortId,
  Table,
  Td,
  Th,
  cx,
} from '../../components/ui';
import { useWarehouses, warehouseLabel } from '../shared';

export function AdminOrderPage() {
  const { id = '' } = useParams();
  const detail = useQuery({
    queryKey: ['admin', 'order', id],
    queryFn: () => admin.order(id),
    refetchInterval: 10_000,
  });
  useDocumentTitle(detail.data ? `Order ${detail.data.order.orderNumber}` : 'Order');

  if (detail.isPending) return <Card><LoadingBlock rows={8} /></Card>;
  if (detail.isError) return <Card><ErrorState error={detail.error} onRetry={() => detail.refetch()} /></Card>;
  return <OrderView detail={detail.data} />;
}

function OrderView({ detail }: { detail: AdminOrderDetail }) {
  const { order } = detail;
  const queryClient = useQueryClient();
  const toast = useToast();
  const [confirmRefund, setConfirmRefund] = useState(false);
  const onUpdated = (updated: AdminOrderDetail) => {
    queryClient.setQueryData(['admin', 'order', order.id], updated);
    void queryClient.invalidateQueries({ queryKey: ['admin', 'orders'] });
  };
  const retry = useMutation({
    mutationFn: () => admin.retryOrder(order.id),
    onSuccess: (updated) => {
      onUpdated(updated);
      toast.success('The current step was sent again.');
    },
  });
  const refund = useMutation({
    mutationFn: () => admin.refundDelivered(detail.paymentId!),
    onSuccess: (updated) => {
      onUpdated(updated);
      setConfirmRefund(false);
      toast.success('Refund requested.');
    },
  });

  return (
    <>
      <PageHeader
        eyebrow={<Link to="/admin/orders" className="hover:text-ink">Orders</Link>}
        title={<span className="font-mono">{order.orderNumber}</span>}
        description={`Placed ${formatDateTime(order.createdAt)}`}
        actions={
          <>
            <OrderStatusBadge status={order.status} />
            {detail.needsAttention && (
              <Badge tone="warning">
                <AlertIcon width={12} height={12} /> Needs attention
              </Badge>
            )}
          </>
        }
      />

      {detail.needsAttention && (
        <div className="mb-6">
          <Alert tone="warning" title="This order’s process has stopped">
            <p>
              A service did not answer{detail.sagaStep ? <> at step <Mono>{detail.sagaStep}</Mono></> : null}, or a refund failed. Retry sends the
              step’s command again; services ignore a command they have already carried out.
            </p>
            {retry.isError && <div className="mt-3"><FormError error={retry.error} /></div>}
            <Button className="mt-3" size="sm" onClick={() => retry.mutate()} loading={retry.isPending}>
              <RefreshIcon /> Retry step
            </Button>
          </Alert>
        </div>
      )}

      <div className="grid gap-6 xl:grid-cols-[1fr_360px]">
        <div className="space-y-6">
          <Card>
            <CardHeader title="Items" />
            <Table label="Items">
              <thead>
                <tr>
                  <Th>Product</Th>
                  <Th>SKU</Th>
                  <Th align="right">Quantity</Th>
                  <Th align="right">Unit price</Th>
                  <Th align="right">Total</Th>
                </tr>
              </thead>
              <tbody>
                {order.lines.map((line) => (
                  <tr key={line.sku}>
                    <Td>
                      <p className="text-ink">{line.productName}</p>
                      <p className="text-xs text-ink-muted">{line.variantName}</p>
                    </Td>
                    <Td><Mono className="text-ink-muted">{line.sku}</Mono></Td>
                    <Td align="right">{line.quantity}</Td>
                    <Td align="right">{formatMoney(line.unitPrice)}</Td>
                    <Td align="right">{formatMoney(line.lineTotal)}</Td>
                  </tr>
                ))}
                <tr>
                  <Td className="font-semibold" />
                  <Td />
                  <Td />
                  <Td align="right" className="font-semibold">Total</Td>
                  <Td align="right" className="font-semibold">{formatMoney(order.total)}</Td>
                </tr>
              </tbody>
            </Table>
          </Card>

          <Card>
            <CardHeader title="History" description="Every status change, with the reason where there is one" />
            <Table label="History">
              <thead>
                <tr>
                  <Th>When</Th>
                  <Th>Status</Th>
                  <Th>Reason</Th>
                </tr>
              </thead>
              <tbody>
                {[...order.history].reverse().map((entry) => (
                  <tr key={`${entry.status}-${entry.occurredAt}`}>
                    <Td className="whitespace-nowrap text-ink-muted tabular">{formatDateTime(entry.occurredAt)}</Td>
                    <Td>{orderStatusLabel(entry.status)}</Td>
                    <Td className="text-ink-muted">{entry.reason ? humanize(entry.reason) : '—'}</Td>
                  </tr>
                ))}
              </tbody>
            </Table>
          </Card>

          <FulfillmentCard orderId={order.id} />
          <EmailsCard orderId={order.id} />
        </div>

        <div className="space-y-6">
          <Card>
            <CardHeader title="Customer" />
            <div className="px-5 py-4">
              <DescriptionList
                items={[
                  ['Account', <Link key="c" to={`/admin/customers/${detail.customerId}`} className="text-accent hover:underline"><ShortId id={detail.customerId} /></Link>],
                  ['Email', order.contactEmail],
                  [
                    'Ship to',
                    <address key="a" className="not-italic">
                      {order.shippingAddress.recipient}, {order.shippingAddress.line1}
                      {order.shippingAddress.line2 ? `, ${order.shippingAddress.line2}` : ''}, {order.shippingAddress.postalCode}{' '}
                      {order.shippingAddress.city}, {order.shippingAddress.countryCode}
                    </address>,
                  ],
                ]}
              />
            </div>
          </Card>

          <Card>
            <CardHeader title="Process" />
            <div className="px-5 py-4">
              <DescriptionList
                items={[
                  ['Saga step', detail.sagaStep ? <Mono key="s">{detail.sagaStep}</Mono> : 'Finished'],
                  ['Payment', detail.paymentId ? <ShortId key="p" id={detail.paymentId} /> : 'None yet'],
                  ['Refund', detail.refundId ? <ShortId key="r" id={detail.refundId} /> : 'None'],
                  ['Shipment', order.shipment ? `${order.shipment.carrier} · ${order.shipment.trackingNumber}` : 'Not shipped'],
                ]}
              />
            </div>
          </Card>

          {order.status === 'DELIVERED' && detail.paymentId && (
            <Card className="p-5">
              <p className="text-sm font-medium text-ink">Refund this order</p>
              <p className="mt-1 text-[13px] text-ink-muted">Returns the full {formatMoney(order.total)} to the customer. Use it for a returned delivery.</p>
              {refund.isError && <div className="mt-3"><FormError error={refund.error} /></div>}
              {confirmRefund ? (
                <div className="mt-4 flex gap-2">
                  <Button variant="danger" size="sm" onClick={() => refund.mutate()} loading={refund.isPending}>
                    Refund {formatMoney(order.total)}
                  </Button>
                  <Button variant="ghost" size="sm" onClick={() => setConfirmRefund(false)}>
                    Keep
                  </Button>
                </div>
              ) : (
                <Button className="mt-4" size="sm" variant="danger" onClick={() => setConfirmRefund(true)}>
                  Refund order
                </Button>
              )}
            </Card>
          )}

          {detail.refundId && detail.paymentId && detail.needsAttention && (
            <ManualRefund paymentId={detail.paymentId} refundId={detail.refundId} orderId={order.id} />
          )}
        </div>
      </div>
    </>
  );
}

/** For a refund the provider refused: the money was returned another way, and this records it. */
export function ManualRefund({ paymentId, refundId, orderId }: { paymentId: string; refundId: string; orderId: string }) {
  const queryClient = useQueryClient();
  const toast = useToast();
  const [reference, setReference] = useState('');
  const record = useMutation({
    mutationFn: () => admin.recordManualRefund(paymentId, refundId, reference.trim()),
    onSuccess: () => {
      setReference('');
      void queryClient.invalidateQueries({ queryKey: ['admin', 'order', orderId] });
      void queryClient.invalidateQueries({ queryKey: ['admin', 'orders'] });
      toast.success('Manual refund recorded.');
    },
  });
  return (
    <Card className="p-5">
      <p className="text-sm font-medium text-ink">Record a manual refund</p>
      <p className="mt-1 text-[13px] text-ink-muted">
        If the provider would not refund, return the money another way, then record it here with the bank or provider reference.
      </p>
      {record.isError && <div className="mt-3"><FormError error={record.error} /></div>}
      <form
        className="mt-4 space-y-3"
        onSubmit={(event) => {
          event.preventDefault();
          record.mutate();
        }}
      >
        <Field label="Reference">
          {(props) => <Input {...props} maxLength={200} value={reference} onChange={(e) => setReference(e.target.value)} placeholder="Bank transfer 2026-12-18 #4471" />}
        </Field>
        <Button type="submit" size="sm" loading={record.isPending} disabled={!reference.trim()}>
          Record refund
        </Button>
      </form>
    </Card>
  );
}

function FulfillmentCard({ orderId }: { orderId: string }) {
  const warehouses = useWarehouses();
  const list = useQuery({ queryKey: ['admin', 'fulfillments', { orderId }], queryFn: () => admin.fulfillments({ orderId, page: 0 }) });
  return (
    <Card>
      <CardHeader title="Fulfillment" />
      {list.isPending ? (
        <LoadingBlock rows={2} />
      ) : list.isError ? (
        <ErrorState error={list.error} onRetry={() => list.refetch()} />
      ) : list.data.items.length === 0 ? (
        <p className="px-5 py-4 text-sm text-ink-muted">Not sent to a warehouse yet. That happens once the order is paid.</p>
      ) : (
        <ul className="divide-y divide-line">
          {list.data.items.map((item) => (
            <li key={item.id}>
              <Link to={`/admin/fulfillment?open=${item.id}`} className="flex items-center justify-between px-5 py-3 text-sm hover:bg-subtle/50">
                <span>
                  {warehouseLabel(warehouses.data, item.warehouseId)} <span className="text-ink-muted">· {item.itemCount} items</span>
                </span>
                <FulfillmentStatusBadge status={item.status} />
              </Link>
            </li>
          ))}
        </ul>
      )}
    </Card>
  );
}

function EmailsCard({ orderId }: { orderId: string }) {
  const list = useQuery({
    queryKey: ['admin', 'notifications', { orderId }],
    queryFn: () => admin.notificationsForOrder(orderId),
  });
  return (
    <Card>
      <CardHeader title="Emails" description="Messages sent to the customer about this order" />
      {list.isPending ? (
        <LoadingBlock rows={2} />
      ) : list.isError ? (
        <ErrorState error={list.error} onRetry={() => list.refetch()} />
      ) : list.data.items.length === 0 ? (
        <p className="px-5 py-4 text-sm text-ink-muted">None yet.</p>
      ) : (
        <ul className="divide-y divide-line">
          {list.data.items.map((item) => (
            <li key={item.id} className={cx('flex items-center justify-between gap-3 px-5 py-3 text-sm')}>
              <span className="text-ink">{humanize(item.type)}</span>
              <span className="flex items-center gap-3">
                <span className="text-[13px] text-ink-muted">{formatDateTime(item.sentAt ?? item.createdAt)}</span>
                <NotificationStatusBadge status={item.status} />
              </span>
            </li>
          ))}
        </ul>
      )}
    </Card>
  );
}
