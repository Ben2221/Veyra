import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router';
import { admin, analytics } from '../../lib/api/endpoints';
import type { FulfillmentStatus } from '../../lib/api/types';
import { useAuth } from '../../lib/auth';
import { formatMinor, formatMoney, formatNumber, formatRelative } from '../../lib/format';
import { useDocumentTitle } from '../../lib/use-document-title';
import { ColumnChart, ChartFrame } from '../../components/charts';
import { AlertIcon, CheckIcon } from '../../components/icons';
import { OrderStatusBadge } from '../../components/status';
import {
  ButtonLink,
  Card,
  CardHeader,
  EmptyState,
  ErrorState,
  LoadingBlock,
  PageHeader,
  Skeleton,
  Stat,
  Table,
  Td,
  Th,
} from '../../components/ui';
import { compactMoneyTick, lastDays, percent, revenueColumns, summariseRevenue } from '../analytics';
import { useWarehouses } from '../shared';

export function OverviewPage() {
  useDocumentTitle('Overview');
  const { hasRole, session } = useAuth();
  const firstName = session.status === 'signed-in' ? session.account?.fullName.split(' ')[0] : undefined;
  return (
    <>
      <PageHeader
        title={firstName ? `Good to see you, ${firstName}` : 'Overview'}
        description={hasRole('ADMIN') ? 'The last 30 days of trading and what needs attention now.' : 'Work waiting in the warehouses.'}
      />
      {hasRole('ADMIN') ? <AdminOverview /> : null}
      <FulfillmentQueue />
    </>
  );
}

function AdminOverview() {
  const range = lastDays(30);
  const revenue = useQuery({ queryKey: ['analytics', 'revenue', range], queryFn: () => analytics.revenue(range) });
  const counts = useQuery({ queryKey: ['analytics', 'orders', range], queryFn: () => analytics.orders(range) });
  const attention = useQuery({
    queryKey: ['admin', 'orders', { needsAttention: true, size: 5 }],
    queryFn: () => admin.orders({ needsAttention: true, page: 0, size: 5 }),
  });
  const recent = useQuery({
    queryKey: ['admin', 'orders', { size: 6 }],
    queryFn: () => admin.orders({ page: 0, size: 6 }),
  });
  const inventory = useQuery({ queryKey: ['analytics', 'inventory', range], queryFn: () => analytics.inventory(range) });
  const summary = revenue.data ? summariseRevenue(revenue.data, range) : null;

  return (
    <div className="space-y-6">
      <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        {summary && counts.data ? (
          <>
            <Stat label="Net revenue" value={formatMinor(summary.netMinor, summary.currency)} detail={`${formatMinor(summary.refundedMinor, summary.currency)} refunded`} />
            <Stat label="Orders placed" value={formatNumber(counts.data.placed)} detail={`${formatNumber(counts.data.paid)} paid`} />
            <Stat
              label="Average paid order"
              value={summary.orders ? formatMinor(Math.round(summary.grossMinor / summary.orders), summary.currency) : '—'}
              detail="Gross revenue per paid order"
            />
            <Stat
              label="Not completed"
              value={percent(counts.data.failed + counts.data.cancelled, counts.data.placed)}
              detail={`${formatNumber(counts.data.failed)} failed, ${formatNumber(counts.data.cancelled)} cancelled`}
              tone={counts.data.failed > 0 ? 'warning' : undefined}
            />
          </>
        ) : revenue.isError || counts.isError ? (
          <Card className="sm:col-span-2 xl:col-span-4">
            <ErrorState error={revenue.error ?? counts.error} onRetry={() => { void revenue.refetch(); void counts.refetch(); }} />
          </Card>
        ) : (
          Array.from({ length: 4 }, (_, index) => <Skeleton key={index} className="h-[108px] rounded-xl" />)
        )}
      </div>

      <div className="grid gap-6 xl:grid-cols-[1fr_380px]">
        <Card>
          <CardHeader
            title="Net revenue per day"
            description={summary?.otherCurrencies.length ? `In ${summary.currency}. Also sold in ${summary.otherCurrencies.join(', ')}.` : 'Gross sales less refunds, by UTC day.'}
            actions={<ButtonLink to="/admin/analytics" size="sm" variant="ghost">Analytics</ButtonLink>}
          />
          <div className="px-5 pt-3 pb-5">
            {revenue.isPending ? (
              <Skeleton className="h-[220px]" />
            ) : revenue.isError ? (
              <ErrorState error={revenue.error} onRetry={() => revenue.refetch()} />
            ) : summary && summary.orders === 0 ? (
              <EmptyState title="No sales in the last 30 days" description="Paid orders appear here the day they are paid." />
            ) : summary ? (
              <ChartFrame
                chart={
                  <ColumnChart
                    data={revenueColumns(summary)}
                    label="Net revenue per day over the last 30 days"
                    formatValue={(value) => formatMinor(value, summary.currency)}
                    formatTick={compactMoneyTick(summary.currency)}
                  />
                }
                table={<RevenueTable days={summary.days.filter((day) => day.orders > 0)} />}
              />
            ) : null}
          </div>
        </Card>

        <Card>
          <CardHeader
            title="Needs attention"
            description="Orders whose process stopped"
            actions={<ButtonLink to="/admin/orders?attention=1" size="sm" variant="ghost">All</ButtonLink>}
          />
          {attention.isPending ? (
            <LoadingBlock rows={3} />
          ) : attention.isError ? (
            <ErrorState error={attention.error} onRetry={() => attention.refetch()} />
          ) : attention.data.items.length === 0 ? (
            <EmptyState icon={<CheckIcon />} title="Nothing is stuck" description="Every order is moving on its own." />
          ) : (
            <ul className="divide-y divide-line">
              {attention.data.items.map((order) => (
                <li key={order.id}>
                  <Link to={`/admin/orders/${order.id}`} className="flex items-center gap-3 px-5 py-3 hover:bg-subtle/60">
                    <AlertIcon className="shrink-0 text-warning" />
                    <div className="min-w-0 flex-1">
                      <p className="whitespace-nowrap font-mono text-[13px] font-medium text-ink">{order.orderNumber}</p>
                      <p className="text-xs text-ink-muted">{formatRelative(order.createdAt)}</p>
                    </div>
                    <OrderStatusBadge status={order.status} />
                  </Link>
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>

      <div className="grid gap-6 xl:grid-cols-[1fr_380px]">
        <Card>
          <CardHeader title="Latest orders" actions={<ButtonLink to="/admin/orders" size="sm" variant="ghost">All orders</ButtonLink>} />
          {recent.isPending ? (
            <LoadingBlock />
          ) : recent.isError ? (
            <ErrorState error={recent.error} onRetry={() => recent.refetch()} />
          ) : recent.data.items.length === 0 ? (
            <EmptyState title="No orders yet" />
          ) : (
            <Table label="Latest orders">
              <thead>
                <tr>
                  <Th>Order</Th>
                  <Th>Placed</Th>
                  <Th>Status</Th>
                  <Th align="right">Total</Th>
                </tr>
              </thead>
              <tbody>
                {recent.data.items.map((order) => (
                  <tr key={order.id} className="hover:bg-subtle/50">
                    <Td>
                      <Link to={`/admin/orders/${order.id}`} className="whitespace-nowrap font-mono text-[13px] font-medium text-ink hover:underline">
                        {order.orderNumber}
                      </Link>
                    </Td>
                    <Td className="text-ink-muted">{formatRelative(order.createdAt)}</Td>
                    <Td><OrderStatusBadge status={order.status} /></Td>
                    <Td align="right">{formatMoney(order.total)}</Td>
                  </tr>
                ))}
              </tbody>
            </Table>
          )}
        </Card>

        <Card>
          <CardHeader title="Low stock" description="Available units, all warehouses" actions={<ButtonLink to="/admin/inventory" size="sm" variant="ghost">Inventory</ButtonLink>} />
          {inventory.isPending ? (
            <LoadingBlock rows={3} />
          ) : inventory.isError ? (
            <ErrorState error={inventory.error} onRetry={() => inventory.refetch()} />
          ) : inventory.data.lowStock.length === 0 ? (
            <EmptyState icon={<CheckIcon />} title="Stock is healthy" description="No SKU has five or fewer units available." />
          ) : (
            <ul className="divide-y divide-line">
              {inventory.data.lowStock.slice(0, 6).map((item) => (
                <li key={item.sku} className="flex items-center justify-between gap-3 px-5 py-3 text-sm">
                  <div className="min-w-0">
                    <p className="truncate text-ink">{item.name}</p>
                    <p className="font-mono text-xs text-ink-muted">{item.sku}</p>
                  </div>
                  <span className={item.available === 0 ? 'font-medium text-negative tabular' : 'text-warning tabular'}>
                    {item.available} left
                  </span>
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>
    </div>
  );
}

export function RevenueTable({ days }: { days: { date: string; currency: string; orders: number; grossMinor: number; refundedMinor: number; netMinor: number }[] }) {
  if (days.length === 0) return <EmptyState title="No sales in this period" />;
  return (
    <Table label="Revenue per day">
      <thead>
        <tr>
          <Th>Day (UTC)</Th>
          <Th align="right">Orders</Th>
          <Th align="right">Gross</Th>
          <Th align="right">Refunded</Th>
          <Th align="right">Net</Th>
        </tr>
      </thead>
      <tbody>
        {days.map((day) => (
          <tr key={`${day.date}-${day.currency}`}>
            <Td className="tabular">{day.date}</Td>
            <Td align="right">{formatNumber(day.orders)}</Td>
            <Td align="right">{formatMinor(day.grossMinor, day.currency)}</Td>
            <Td align="right">{formatMinor(day.refundedMinor, day.currency)}</Td>
            <Td align="right">{formatMinor(day.netMinor, day.currency)}</Td>
          </tr>
        ))}
      </tbody>
    </Table>
  );
}

const OPEN_STEPS: FulfillmentStatus[] = ['ASSIGNED', 'PICKING', 'PACKED'];

function FulfillmentQueue() {
  const warehouses = useWarehouses();
  const steps = useQuery({
    queryKey: ['admin', 'fulfillment', 'counts'],
    queryFn: async () => {
      const pages = await Promise.all(OPEN_STEPS.map((status) => admin.fulfillments({ status, page: 0 })));
      return OPEN_STEPS.map((status, index) => ({ status, count: pages[index]?.totalItems ?? 0 }));
    },
    refetchInterval: 30_000,
  });
  const labels: Record<string, string> = { ASSIGNED: 'To pick', PICKING: 'Being picked', PACKED: 'Packed, to ship' };

  return (
    <div className="mt-6 grid gap-6 xl:grid-cols-[1fr_380px]">
      <Card>
        <CardHeader
          title="Fulfillment queue"
          description="Orders waiting at each step, all warehouses"
          actions={<ButtonLink to="/admin/fulfillment" size="sm" variant="ghost">Open queue</ButtonLink>}
        />
        {steps.isPending ? (
          <LoadingBlock rows={2} />
        ) : steps.isError ? (
          <ErrorState error={steps.error} onRetry={() => steps.refetch()} />
        ) : (
          <div className="grid grid-cols-3 divide-x divide-line">
            {steps.data.map((step) => (
              <Link key={step.status} to={`/admin/fulfillment?status=${step.status}`} className="px-5 py-5 hover:bg-subtle/60">
                <p className="text-[13px] text-ink-muted">{labels[step.status]}</p>
                <p className="mt-1 text-2xl font-semibold text-ink tabular">{formatNumber(step.count)}</p>
              </Link>
            ))}
          </div>
        )}
      </Card>
      <Card>
        <CardHeader title="Warehouses" actions={<ButtonLink to="/admin/warehouses" size="sm" variant="ghost">Manage</ButtonLink>} />
        {warehouses.isPending ? (
          <LoadingBlock rows={2} />
        ) : warehouses.isError ? (
          <ErrorState error={warehouses.error} onRetry={() => warehouses.refetch()} />
        ) : (
          <ul className="divide-y divide-line">
            {warehouses.data.map((warehouse) => {
              const load = warehouse.dailyCapacity ? warehouse.openOrders / warehouse.dailyCapacity : 0;
              return (
                <li key={warehouse.id} className="px-5 py-3">
                  <div className="flex items-center justify-between text-sm">
                    <span className="font-medium text-ink">
                      {warehouse.code} <span className="font-normal text-ink-muted">· {warehouse.name}</span>
                    </span>
                    <span className="text-[13px] text-ink-muted tabular">
                      {warehouse.active ? `${warehouse.openOrders} / ${warehouse.dailyCapacity} a day` : 'Inactive'}
                    </span>
                  </div>
                  <div className="mt-2 h-1.5 overflow-hidden rounded-full bg-subtle" role="meter" aria-label={`${warehouse.code} load`} aria-valuenow={Math.round(load * 100)} aria-valuemin={0} aria-valuemax={100}>
                    <div className={load > 0.9 ? 'h-full bg-warning' : 'h-full bg-accent'} style={{ width: `${Math.min(100, load * 100)}%` }} />
                  </div>
                </li>
              );
            })}
          </ul>
        )}
      </Card>
    </div>
  );
}
