import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Link } from 'react-router';
import { admin } from '../../lib/api/endpoints';
import type { OrderStatus } from '../../lib/api/types';
import { formatDateTime, formatMoney } from '../../lib/format';
import { useDocumentTitle } from '../../lib/use-document-title';
import { AlertIcon, ReturnIcon } from '../../components/icons';
import { OrderStatusBadge } from '../../components/status';
import { Alert, Badge, Card, CardHeader, EmptyState, ErrorState, LoadingBlock, PageHeader, Pagination, ShortId, Table, Td, Th, cx } from '../../components/ui';
import { useListParams } from '../shared';

/**
 * Refunds are steps of an order: a paid order that is cancelled, or a delivered order refunded by
 * an administrator. So they are listed by the order's status, and a failed refund shows up as an
 * order that needs attention.
 */
export function RefundsPage() {
  useDocumentTitle('Refunds');
  const { values, page, set } = useListParams(['view'] as const);
  const status: OrderStatus = values.view === 'done' ? 'REFUNDED' : 'REFUND_PENDING';
  const pendingCount = useQuery({
    queryKey: ['admin', 'orders', { status: 'REFUND_PENDING', size: 1 }],
    queryFn: () => admin.orders({ status: 'REFUND_PENDING', page: 0, size: 1 }),
  });
  const list = useQuery({
    queryKey: ['admin', 'orders', { status, page }],
    queryFn: () => admin.orders({ status, page }),
    placeholderData: keepPreviousData,
    refetchInterval: 15_000,
  });
  const stuck = useQuery({
    queryKey: ['admin', 'orders', { status: 'REFUND_PENDING', needsAttention: true }],
    queryFn: () => admin.orders({ status: 'REFUND_PENDING', needsAttention: true, page: 0, size: 100 }),
  });
  const stuckIds = new Set(stuck.data?.items.map((order) => order.id));

  return (
    <>
      <PageHeader
        title="Refunds"
        description="Money returned for cancelled paid orders and for delivered orders that came back. To refund a delivered order, open it."
      />
      {stuck.data && stuck.data.totalItems > 0 && (
        <div className="mb-6">
          <Alert tone="warning" title={`${stuck.data.totalItems} ${stuck.data.totalItems === 1 ? 'refund has' : 'refunds have'} stopped`}>
            The provider refused or did not answer. Open the order to retry, or to record a refund made another way.
          </Alert>
        </div>
      )}
      <Card>
        <CardHeader
          title={status === 'REFUND_PENDING' ? 'In progress' : 'Completed'}
          actions={
            <div role="group" aria-label="View" className="inline-flex rounded-lg border border-line bg-surface p-0.5">
              {[
                { value: '', label: `In progress${pendingCount.data ? ` · ${pendingCount.data.totalItems}` : ''}` },
                { value: 'done', label: 'Completed' },
              ].map((option) => (
                <button
                  key={option.value}
                  type="button"
                  aria-pressed={values.view === option.value}
                  onClick={() => set({ view: option.value })}
                  className={cx('rounded-md px-3 py-1.5 text-[13px]', values.view === option.value ? 'bg-subtle font-medium text-ink' : 'text-ink-muted hover:text-ink')}
                >
                  {option.label}
                </button>
              ))}
            </div>
          }
        />
        {list.isPending ? (
          <LoadingBlock rows={6} />
        ) : list.isError ? (
          <ErrorState error={list.error} onRetry={() => list.refetch()} />
        ) : list.data.items.length === 0 ? (
          <EmptyState icon={<ReturnIcon />} title={status === 'REFUND_PENDING' ? 'No refunds in progress' : 'No refunds yet'} />
        ) : (
          <div className={cx(list.isPlaceholderData && 'opacity-60')}>
            <Table label="Refunds">
              <thead>
                <tr>
                  <Th>Order</Th>
                  <Th>Customer</Th>
                  <Th>Placed</Th>
                  <Th>Status</Th>
                  <Th align="right">Amount</Th>
                </tr>
              </thead>
              <tbody>
                {list.data.items.map((order) => (
                  <tr key={order.id} className="hover:bg-subtle/50">
                    <Td>
                      <Link to={`/admin/orders/${order.id}`} className="whitespace-nowrap font-mono text-[13px] font-medium text-ink hover:underline">
                        {order.orderNumber}
                      </Link>
                    </Td>
                    <Td>
                      <Link to={`/admin/customers/${order.customerId}`} className="hover:underline">
                        <ShortId id={order.customerId} />
                      </Link>
                    </Td>
                    <Td className="text-ink-muted">{formatDateTime(order.createdAt)}</Td>
                    <Td>
                      <div className="flex items-center gap-2">
                        <OrderStatusBadge status={order.status} />
                        {stuckIds.has(order.id) && (
                          <Badge tone="warning">
                            <AlertIcon width={12} height={12} /> Stopped
                          </Badge>
                        )}
                      </div>
                    </Td>
                    <Td align="right">{formatMoney(order.total)}</Td>
                  </tr>
                ))}
              </tbody>
            </Table>
            <Pagination page={list.data.page} totalPages={list.data.totalPages} totalItems={list.data.totalItems} noun="orders" onChange={(next) => set({ page: String(next), view: values.view })} />
          </div>
        )}
      </Card>
    </>
  );
}
