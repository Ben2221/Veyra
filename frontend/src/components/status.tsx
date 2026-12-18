import type {
  FulfillmentStatus,
  NotificationStatus,
  OrderStatus,
  PaymentStatus,
  StockStatus,
} from '../lib/api/types';
import { humanize, orderStatusLabel } from '../lib/format';
import { Badge, Dot, type Tone } from './ui';

const orderTones: Record<OrderStatus, Tone> = {
  PENDING: 'neutral',
  INVENTORY_RESERVED: 'neutral',
  PAYMENT_PENDING: 'warning',
  CONFIRMED: 'info',
  PROCESSING: 'info',
  SHIPPED: 'accent',
  DELIVERED: 'positive',
  CANCELLATION_PENDING: 'warning',
  CANCELLED: 'neutral',
  FAILED: 'negative',
  REFUND_PENDING: 'warning',
  REFUNDED: 'neutral',
};

export function orderTone(status: OrderStatus): Tone {
  return orderTones[status] ?? 'neutral';
}

export function OrderStatusBadge({ status }: { status: OrderStatus }) {
  const tone = orderTone(status);
  return (
    <Badge tone={tone}>
      <Dot tone={tone} />
      {orderStatusLabel(status)}
    </Badge>
  );
}

const paymentTones: Record<PaymentStatus, Tone> = {
  REQUESTED: 'neutral',
  OPEN: 'warning',
  SUCCEEDED: 'positive',
  FAILED: 'negative',
};

export function PaymentStatusBadge({ status }: { status: PaymentStatus }) {
  return <Badge tone={paymentTones[status]}>{humanize(status)}</Badge>;
}

const fulfillmentTones: Record<FulfillmentStatus, Tone> = {
  ASSIGNED: 'neutral',
  PICKING: 'info',
  PACKED: 'info',
  SHIPPED: 'accent',
  DELIVERED: 'positive',
  CANCELLED: 'neutral',
};

export function FulfillmentStatusBadge({ status }: { status: FulfillmentStatus }) {
  return <Badge tone={fulfillmentTones[status]}>{humanize(status)}</Badge>;
}

const notificationTones: Record<NotificationStatus, Tone> = { PENDING: 'warning', SENT: 'positive', FAILED: 'negative' };

export function NotificationStatusBadge({ status }: { status: NotificationStatus }) {
  return <Badge tone={notificationTones[status]}>{humanize(status)}</Badge>;
}

export function StockBadge({ stock }: { stock: StockStatus | null | undefined }) {
  if (stock === 'OUT_OF_STOCK') return <Badge tone="negative">Out of stock</Badge>;
  if (stock === 'LOW_STOCK') return <Badge tone="warning">Only a few left</Badge>;
  if (stock === 'IN_STOCK') return <Badge tone="positive">In stock</Badge>;
  return null;
}
