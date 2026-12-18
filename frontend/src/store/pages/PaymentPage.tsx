import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState, type ReactNode } from 'react';
import { Link, useParams } from 'react-router';
import { ApiError } from '../../lib/api/client';
import { orders, payments } from '../../lib/api/endpoints';
import type { OrderDetail, OrderStatus, SimulatorScenario } from '../../lib/api/types';
import { formatDateTime, formatMoney, humanize } from '../../lib/format';
import { useDocumentTitle } from '../../lib/use-document-title';
import { AlertIcon, CheckIcon, CardIcon } from '../../components/icons';
import { OrderStatusBadge } from '../../components/status';
import { Alert, Button, ButtonLink, ErrorState, FormError, LoadingBlock, Select, Spinner } from '../../components/ui';
import { cartKey } from '../cart';

const BEFORE_PAYMENT: OrderStatus[] = ['PENDING', 'INVENTORY_RESERVED'];
const PAID: OrderStatus[] = ['CONFIRMED', 'PROCESSING', 'SHIPPED', 'DELIVERED'];
const ENDED: OrderStatus[] = ['CANCELLED', 'FAILED', 'REFUND_PENDING', 'REFUNDED', 'CANCELLATION_PENDING'];

const scenarios: [SimulatorScenario, string][] = [
  ['APPROVE', 'Payment approved'],
  ['DECLINE', 'Card declined'],
  ['APPROVE_WITHOUT_WEBHOOK', 'Approved, notification lost'],
  ['APPROVE_WITH_REPEATED_WEBHOOK', 'Approved, notification repeated'],
  ['APPROVE_BUT_REJECT_FIRST_REFUND', 'Approved, first refund rejected'],
];

/**
 * Follows the order from placement to payment. The order is accepted before stock is checked,
 * so the page waits for the saga to reserve stock and open a payment, then lets the customer pay
 * at the provider. Whether the payment succeeded is learned from the order, which hears it from the
 * provider's webhook: the browser's own answer is never trusted.
 */
export function PaymentPage() {
  const { id = '' } = useParams();
  const queryClient = useQueryClient();
  const [paidAt, setPaidAt] = useState<number | null>(null);

  const order = useQuery({
    queryKey: ['order', id],
    queryFn: () => orders.get(id),
    refetchInterval: (query) => {
      const status = query.state.data?.status;
      if (!status) return 1500;
      if (BEFORE_PAYMENT.includes(status) || status === 'CANCELLATION_PENDING') return 1000;
      if (status === 'PAYMENT_PENDING') return paidAt ? 1000 : 5000;
      return false;
    },
  });
  useDocumentTitle(order.data ? `Pay for ${order.data.orderNumber}` : 'Payment');

  // The server empties the cart once the order is confirmed; the header's count follows.
  const confirmed = order.data ? PAID.includes(order.data.status) : false;
  useEffect(() => {
    if (confirmed) void queryClient.invalidateQueries({ queryKey: cartKey });
  }, [confirmed, queryClient]);

  const status = order.data?.status;
  const payment = useQuery({
    queryKey: ['payment-for-order', id],
    queryFn: () => payments.start(id),
    enabled: status === 'PAYMENT_PENDING',
    // The saga opens the payment a moment after the order reaches this step.
    retry: (failures, error) => failures < 20 && error instanceof ApiError && error.code === 'PAYMENT_NOT_READY',
    retryDelay: 1000,
    staleTime: Infinity,
  });

  const pay = useMutation({
    mutationFn: (scenario: SimulatorScenario) => payments.payAtProvider(payment.data!, scenario),
    onSuccess: (outcome) => {
      if (outcome === 'approved') {
        setPaidAt(Date.now());
        void queryClient.invalidateQueries({ queryKey: ['order', id] });
      }
    },
  });

  if (order.isPending) return <Shell><LoadingBlock label="Loading your order" /></Shell>;
  if (order.isError) return <Shell><ErrorState error={order.error} onRetry={() => order.refetch()} /></Shell>;

  const data = order.data;
  return (
    <Shell>
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <p className="text-[13px] text-ink-muted">Order {data.orderNumber}</p>
          <h1 className="mt-1 text-2xl font-semibold tracking-tight text-ink">{heading(data.status, paidAt !== null)}</h1>
        </div>
        <OrderStatusBadge status={data.status} />
      </div>

      <div className="mt-8 rounded-xl border border-line bg-surface p-6">
        {BEFORE_PAYMENT.includes(data.status) && (
          <Waiting title="Reserving your items" text="We are setting aside stock for your order. This usually takes a second or two." />
        )}

        {data.status === 'PAYMENT_PENDING' && paidAt !== null && (
          <Waiting title="Confirming your payment" text="The payment provider is telling us about your payment." />
        )}

        {data.status === 'PAYMENT_PENDING' && paidAt === null && (
          <PayPanel
            order={data}
            loading={payment.isPending}
            error={payment.error}
            payBefore={payment.data?.payBefore ?? null}
            canPay={Boolean(payment.data?.checkoutUrl)}
            paying={pay.isPending}
            declined={pay.data === 'declined'}
            payError={pay.error}
            onPay={(scenario) => pay.mutate(scenario)}
          />
        )}

        {PAID.includes(data.status) && (
          <Outcome
            tone="positive"
            title="Thank you. Your order is confirmed."
            text={`We have received ${formatMoney(data.total)} and sent a confirmation to ${data.contactEmail}.`}
            orderId={data.id}
          />
        )}

        {ENDED.includes(data.status) && (
          <Outcome tone="negative" title={endedTitle(data)} text={endedText(data)} orderId={data.id} />
        )}
      </div>

      <OrderLines order={data} />
    </Shell>
  );
}

function Shell({ children }: { children: ReactNode }) {
  return <div className="mx-auto max-w-2xl px-4 py-10 sm:px-6">{children}</div>;
}

function heading(status: OrderStatus, paid: boolean): string {
  if (BEFORE_PAYMENT.includes(status)) return 'Placing your order';
  if (status === 'PAYMENT_PENDING') return paid ? 'Almost done' : 'Pay for your order';
  if (PAID.includes(status)) return 'Order confirmed';
  return 'Order not completed';
}

function lastReason(order: OrderDetail): string | null {
  return [...order.history].reverse().find((entry) => entry.reason)?.reason ?? null;
}

function endedTitle(order: OrderDetail): string {
  if (order.status === 'CANCELLED' || order.status === 'CANCELLATION_PENDING') return 'This order was cancelled';
  if (order.status === 'REFUND_PENDING' || order.status === 'REFUNDED') return 'This order was cancelled and refunded';
  return 'We could not complete this order';
}

function endedText(order: OrderDetail): string {
  const reason = lastReason(order);
  if (order.status === 'FAILED' && reason) {
    if (/stock|inventory|unavailable/i.test(reason)) return 'Some items sold out before we could reserve them. You have not been charged.';
    if (/payment|expired|attempts/i.test(reason)) return 'The payment was not completed in time. You have not been charged.';
    return `${humanize(reason)}. You have not been charged.`;
  }
  if (order.status === 'REFUND_PENDING') return 'Your payment is being returned to you.';
  return 'No payment was taken for this order.';
}

function Waiting({ title, text }: { title: string; text: string }) {
  return (
    <div role="status" className="flex items-start gap-4">
      <Spinner className="mt-0.5 size-5 text-accent" />
      <div>
        <p className="font-medium text-ink">{title}</p>
        <p className="mt-0.5 text-sm text-ink-muted">{text}</p>
      </div>
    </div>
  );
}

function PayPanel({
  order,
  loading,
  error,
  payBefore,
  canPay,
  paying,
  declined,
  payError,
  onPay,
}: {
  order: OrderDetail;
  loading: boolean;
  error: unknown;
  payBefore: string | null;
  canPay: boolean;
  paying: boolean;
  declined: boolean;
  payError: unknown;
  onPay: (scenario: SimulatorScenario) => void;
}) {
  const [scenario, setScenario] = useState<SimulatorScenario>('APPROVE');
  if (loading) return <Waiting title="Opening the payment" text="Connecting to the payment provider." />;
  if (error) return <ErrorState error={error} title="The payment could not be opened" />;

  return (
    <div>
      <div className="flex items-center justify-between gap-4">
        <div className="flex items-center gap-3">
          <div className="grid size-10 place-items-center rounded-lg bg-accent-soft text-accent">
            <CardIcon />
          </div>
          <div>
            <p className="font-medium text-ink">Amount due</p>
            {payBefore && <p className="text-[13px] text-ink-muted">Pay before {formatDateTime(payBefore)}</p>}
          </div>
        </div>
        <p className="text-2xl font-semibold text-ink tabular">{formatMoney(order.total)}</p>
      </div>

      <div className="mt-6">
        <Alert tone="info" title="Test payment">
          This environment uses Veyra’s payment simulator in place of a real provider. No card is needed and no money
          moves. Choose what the simulated provider should do.
        </Alert>
      </div>

      <div className="mt-5 flex flex-col gap-3 sm:flex-row sm:items-end">
        <label className="flex-1 text-[13px] font-medium text-ink">
          Simulated outcome
          <Select className="mt-1.5" value={scenario} onChange={(event) => setScenario(event.target.value as SimulatorScenario)}>
            {scenarios.map(([value, label]) => (
              <option key={value} value={value}>
                {label}
              </option>
            ))}
          </Select>
        </label>
        <Button variant="primary" size="lg" onClick={() => onPay(scenario)} loading={paying} disabled={!canPay}>
          Pay {formatMoney(order.total)}
        </Button>
      </div>

      {declined && (
        <div className="mt-4">
          <Alert tone="negative" title="The payment was declined">
            Nothing was charged. You can try again until the payment window closes.
          </Alert>
        </div>
      )}
      {payError ? <div className="mt-4"><FormError error={payError} /></div> : null}
    </div>
  );
}

function Outcome({
  tone,
  title,
  text,
  orderId,
}: {
  tone: 'positive' | 'negative';
  title: string;
  text: string;
  orderId: string;
}) {
  return (
    <div role="status" className="flex items-start gap-4">
      <div
        className={
          tone === 'positive'
            ? 'grid size-10 shrink-0 place-items-center rounded-full bg-positive-soft text-positive'
            : 'grid size-10 shrink-0 place-items-center rounded-full bg-negative-soft text-negative'
        }
      >
        {tone === 'positive' ? <CheckIcon width={18} height={18} /> : <AlertIcon width={18} height={18} />}
      </div>
      <div>
        <p className="font-medium text-ink">{title}</p>
        <p className="mt-0.5 text-sm text-ink-muted">{text}</p>
        <div className="mt-5 flex flex-wrap gap-2">
          <ButtonLink to={`/account/orders/${orderId}`} variant="primary">
            Track this order
          </ButtonLink>
          <ButtonLink to="/products">Continue shopping</ButtonLink>
        </div>
      </div>
    </div>
  );
}

function OrderLines({ order }: { order: OrderDetail }) {
  return (
    <section aria-label="Items" className="mt-8">
      <h2 className="text-[15px] font-semibold text-ink">Items</h2>
      <ul className="mt-3 divide-y divide-line border-y border-line text-sm">
        {order.lines.map((line) => (
          <li key={line.sku} className="flex justify-between gap-4 py-3">
            <span className="text-ink">
              {line.productName} <span className="text-ink-muted">· {line.variantName} · {line.quantity} ×</span>
            </span>
            <span className="tabular">{formatMoney(line.lineTotal)}</span>
          </li>
        ))}
      </ul>
      <div className="mt-3 flex justify-between text-sm font-semibold">
        <span>Total</span>
        <span className="tabular">{formatMoney(order.total)}</span>
      </div>
      <p className="mt-6 text-[13px] text-ink-muted">
        You can follow this order at any time from{' '}
        <Link to="/account/orders" className="text-ink underline underline-offset-4">
          your orders
        </Link>
        .
      </p>
    </section>
  );
}
