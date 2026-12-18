import { useQuery } from '@tanstack/react-query';
import { analytics } from '../../lib/api/endpoints';
import { formatMinor, formatNumber, humanize } from '../../lib/format';
import { useDocumentTitle } from '../../lib/use-document-title';
import { BarList, ChartFrame, ColumnChart } from '../../components/charts';
import {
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
  cx,
} from '../../components/ui';
import { compactMoneyTick, lastDays, percent, revenueColumns, summariseRevenue } from '../analytics';
import { useListParams } from '../shared';
import { RevenueTable } from './OverviewPage';

const RANGES = [
  { days: 7, label: '7 days' },
  { days: 30, label: '30 days' },
  { days: 90, label: '90 days' },
  { days: 365, label: '12 months' },
];

function hours(value: number | null): string {
  if (value === null) return '—';
  return value < 48 ? `${value.toFixed(1)} h` : `${(value / 24).toFixed(1)} d`;
}

export function AnalyticsPage() {
  useDocumentTitle('Analytics');
  const { values, set } = useListParams(['days'] as const);
  const days = RANGES.some((range) => String(range.days) === values.days) ? Number(values.days) : 30;
  const range = lastDays(days);

  const revenue = useQuery({ queryKey: ['analytics', 'revenue', range], queryFn: () => analytics.revenue(range) });
  const counts = useQuery({ queryKey: ['analytics', 'orders', range], queryFn: () => analytics.orders(range) });
  const products = useQuery({ queryKey: ['analytics', 'products', range], queryFn: () => analytics.products(range, 10) });
  const inventory = useQuery({ queryKey: ['analytics', 'inventory', range], queryFn: () => analytics.inventory(range) });
  const fulfillment = useQuery({ queryKey: ['analytics', 'fulfillment', range], queryFn: () => analytics.fulfillment(range) });
  const summary = revenue.data ? summariseRevenue(revenue.data, range) : null;

  return (
    <>
      <PageHeader
        title="Analytics"
        description={`From ${range.from} to ${range.to}, by UTC day. Built from order events, so the last minute may not be counted yet.`}
        actions={
          <div role="group" aria-label="Period" className="inline-flex rounded-lg border border-line bg-surface p-0.5">
            {RANGES.map((option) => (
              <button
                key={option.days}
                type="button"
                aria-pressed={option.days === days}
                onClick={() => set({ days: String(option.days) })}
                className={cx(
                  'rounded-md px-3 py-1.5 text-[13px] transition-colors',
                  option.days === days ? 'bg-subtle font-medium text-ink' : 'text-ink-muted hover:text-ink',
                )}
              >
                {option.label}
              </button>
            ))}
          </div>
        }
      />

      <div className="space-y-6">
        <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
          {summary ? (
            <>
              <Stat label="Gross revenue" value={formatMinor(summary.grossMinor, summary.currency)} detail={`${formatNumber(summary.orders)} paid orders`} />
              <Stat label="Refunded" value={formatMinor(summary.refundedMinor, summary.currency)} detail={percent(summary.refundedMinor, summary.grossMinor) + ' of gross'} />
              <Stat label="Net revenue" value={formatMinor(summary.netMinor, summary.currency)} detail={summary.otherCurrencies.length ? `${summary.currency} only` : undefined} />
              <Stat
                label="Average paid order"
                value={summary.orders ? formatMinor(Math.round(summary.grossMinor / summary.orders), summary.currency) : '—'}
              />
            </>
          ) : revenue.isError ? (
            <Card className="sm:col-span-2 xl:col-span-4"><ErrorState error={revenue.error} onRetry={() => revenue.refetch()} /></Card>
          ) : (
            Array.from({ length: 4 }, (_, index) => <Skeleton key={index} className="h-[108px] rounded-xl" />)
          )}
        </div>

        <Card>
          <CardHeader title="Net revenue per day" description={summary?.otherCurrencies.length ? `In ${summary.currency}. Other currencies: ${summary.otherCurrencies.join(', ')}.` : 'Gross sales less refunds.'} />
          <div className="px-5 pt-3 pb-5">
            {!summary ? (
              revenue.isError ? null : <Skeleton className="h-[240px]" />
            ) : summary.orders === 0 ? (
              <EmptyState title="No sales in this period" />
            ) : (
              <ChartFrame
                chart={
                  <ColumnChart
                    height={240}
                    data={revenueColumns(summary)}
                    label={`Net revenue per day over the last ${days} days`}
                    formatValue={(value) => formatMinor(value, summary.currency)}
                    formatTick={compactMoneyTick(summary.currency)}
                  />
                }
                table={<RevenueTable days={summary.days.filter((day) => day.orders > 0)} />}
              />
            )}
          </div>
        </Card>

        <div className="grid gap-6 xl:grid-cols-2">
          <Card>
            <CardHeader title="Order funnel" description="Orders placed in the period, and how far they got" />
            <div className="px-5 py-5">
              {counts.isPending ? (
                <Skeleton className="h-[160px]" />
              ) : counts.isError ? (
                <ErrorState error={counts.error} onRetry={() => counts.refetch()} />
              ) : counts.data.placed === 0 ? (
                <EmptyState title="No orders placed in this period" />
              ) : (
                <ChartFrame
                  chart={
                    <BarList
                      label="Order funnel"
                      formatValue={formatNumber}
                      data={(['placed', 'paid', 'shipped', 'delivered'] as const).map((step) => ({
                        key: step,
                        label: humanize(step),
                        value: counts.data[step],
                        details: [
                          ['Orders', formatNumber(counts.data[step])],
                          ['Of placed', percent(counts.data[step], counts.data.placed)],
                        ],
                      }))}
                    />
                  }
                  table={
                    <Table label="Order funnel">
                      <thead><tr><Th>Step</Th><Th align="right">Orders</Th><Th align="right">Of placed</Th></tr></thead>
                      <tbody>
                        {(['placed', 'paid', 'confirmed', 'shipped', 'delivered'] as const).map((step) => (
                          <tr key={step}>
                            <Td>{humanize(step)}</Td>
                            <Td align="right">{formatNumber(counts.data[step])}</Td>
                            <Td align="right">{percent(counts.data[step], counts.data.placed)}</Td>
                          </tr>
                        ))}
                      </tbody>
                    </Table>
                  }
                />
              )}
            </div>
            {counts.data && counts.data.placed > 0 && (
              <div className="grid grid-cols-3 divide-x divide-line border-t border-line text-sm">
                {(['cancelled', 'failed', 'refunded'] as const).map((outcome) => (
                  <div key={outcome} className="px-5 py-3">
                    <p className="text-[13px] text-ink-muted">{humanize(outcome)}</p>
                    <p className="mt-0.5 font-medium text-ink tabular">
                      {formatNumber(counts.data[outcome])} <span className="font-normal text-ink-faint">· {percent(counts.data[outcome], counts.data.placed)}</span>
                    </p>
                  </div>
                ))}
              </div>
            )}
            {counts.data && Object.keys(counts.data.failureReasons).length > 0 && (
              <div className="border-t border-line px-5 py-3">
                <p className="text-[13px] text-ink-muted">Why orders failed</p>
                <ul className="mt-1.5 flex flex-wrap gap-x-5 gap-y-1 text-sm">
                  {Object.entries(counts.data.failureReasons).map(([reason, count]) => (
                    <li key={reason} className="text-ink">
                      {humanize(reason)} <span className="text-ink-muted tabular">{count}</span>
                    </li>
                  ))}
                </ul>
              </div>
            )}
          </Card>

          <Card>
            <CardHeader title="Best-selling products" description="By revenue of paid orders, including units refunded later" />
            {products.isPending ? (
              <LoadingBlock />
            ) : products.isError ? (
              <ErrorState error={products.error} onRetry={() => products.refetch()} />
            ) : products.data.length === 0 ? (
              <EmptyState title="Nothing sold in this period" />
            ) : (
              <Table label="Best-selling products">
                <thead>
                  <tr>
                    <Th>Product</Th>
                    <Th align="right">Units</Th>
                    <Th align="right">Refunded</Th>
                    <Th align="right">Revenue</Th>
                  </tr>
                </thead>
                <tbody>
                  {products.data.map((product) => (
                    <tr key={`${product.sku}-${product.currency}`}>
                      <Td>
                        <p className="text-ink">{product.name}</p>
                        <p className="font-mono text-xs text-ink-muted">{product.sku}</p>
                      </Td>
                      <Td align="right">{formatNumber(product.unitsSold)}</Td>
                      <Td align="right" className={product.unitsRefunded ? 'text-warning' : 'text-ink-faint'}>
                        {formatNumber(product.unitsRefunded)}
                      </Td>
                      <Td align="right">{formatMinor(product.revenueMinor, product.currency)}</Td>
                    </tr>
                  ))}
                </tbody>
              </Table>
            )}
          </Card>
        </div>

        <div className="grid gap-6 2xl:grid-cols-2">
          <Card>
            <CardHeader title="Warehouse performance" description="Hours from payment to shipping, and in transit" />
            {fulfillment.isPending ? (
              <LoadingBlock />
            ) : fulfillment.isError ? (
              <ErrorState error={fulfillment.error} onRetry={() => fulfillment.refetch()} />
            ) : (
              <Table label="Warehouse performance">
                <thead>
                  <tr>
                    <Th>Warehouse</Th>
                    <Th align="right">Open</Th>
                    <Th align="right">Shipped</Th>
                    <Th align="right">To ship, median</Th>
                    <Th align="right">Slowest 10%</Th>
                    <Th align="right">In transit</Th>
                  </tr>
                </thead>
                <tbody>
                  {fulfillment.data.map((warehouse) => (
                    <tr key={warehouse.warehouseId}>
                      <Td>
                        <p className="font-medium text-ink">{warehouse.code}</p>
                        <p className="text-xs text-ink-muted">{warehouse.active ? warehouse.name : `${warehouse.name} · inactive`}</p>
                      </Td>
                      <Td align="right">{formatNumber(warehouse.openOrders)}</Td>
                      <Td align="right">{formatNumber(warehouse.shipped)}</Td>
                      <Td align="right">{hours(warehouse.medianHoursToShip)}</Td>
                      <Td align="right">{hours(warehouse.slowestTenthHoursToShip)}</Td>
                      <Td align="right">{hours(warehouse.medianHoursInTransit)}</Td>
                    </tr>
                  ))}
                </tbody>
              </Table>
            )}
          </Card>

          <Card>
            <CardHeader
              title="Inventory health"
              description={inventory.data ? `${formatNumber(inventory.data.skus)} SKUs · ${formatNumber(inventory.data.unitsOnHand)} units on hand · ${formatNumber(inventory.data.unitsReserved)} reserved` : 'Current stock'}
            />
            {inventory.isPending ? (
              <LoadingBlock />
            ) : inventory.isError ? (
              <ErrorState error={inventory.error} onRetry={() => inventory.refetch()} />
            ) : (
              <div className="divide-y divide-line">
                <div>
                  <p className="px-5 pt-4 pb-2 text-[13px] font-medium text-ink">Lost sales: orders that failed for lack of stock</p>
                  {inventory.data.shortages.length === 0 ? (
                    <p className="px-5 pb-4 text-sm text-ink-muted">None in this period.</p>
                  ) : (
                    <ul className="px-5 pb-4 text-sm">
                      {inventory.data.shortages.map((item) => (
                        <li key={item.sku} className="flex justify-between py-1">
                          <span className="text-ink">{item.name} <span className="font-mono text-xs text-ink-muted">{item.sku}</span></span>
                          <span className="text-negative tabular">{item.orders} {item.orders === 1 ? 'order' : 'orders'}</span>
                        </li>
                      ))}
                    </ul>
                  )}
                </div>
                <div>
                  <p className="px-5 pt-4 pb-2 text-[13px] font-medium text-ink">Five or fewer available</p>
                  {inventory.data.lowStock.length === 0 ? (
                    <p className="px-5 pb-4 text-sm text-ink-muted">Every SKU has more than five units available.</p>
                  ) : (
                    <Table label="Low stock">
                      <thead><tr><Th>SKU</Th><Th align="right">On hand</Th><Th align="right">Reserved</Th><Th align="right">Available</Th></tr></thead>
                      <tbody>
                        {inventory.data.lowStock.map((item) => (
                          <tr key={item.sku}>
                            <Td><p className="text-ink">{item.name}</p><p className="font-mono text-xs text-ink-muted">{item.sku}</p></Td>
                            <Td align="right">{item.onHand}</Td>
                            <Td align="right">{item.reserved}</Td>
                            <Td align="right" className={item.available === 0 ? 'font-medium text-negative' : 'text-warning'}>{item.available}</Td>
                          </tr>
                        ))}
                      </tbody>
                    </Table>
                  )}
                </div>
              </div>
            )}
          </Card>
        </div>
      </div>
    </>
  );
}
