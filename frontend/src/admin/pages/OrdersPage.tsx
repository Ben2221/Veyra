import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Link } from 'react-router';
import { admin } from '../../lib/api/endpoints';
import { ORDER_STATUSES, type OrderStatus } from '../../lib/api/types';
import { formatDateTime, formatMoney, orderStatusLabel } from '../../lib/format';
import { useDocumentTitle } from '../../lib/use-document-title';
import { ReceiptIcon, XIcon } from '../../components/icons';
import { OrderStatusBadge } from '../../components/status';
import {
  Button,
  Card,
  Checkbox,
  EmptyState,
  ErrorState,
  LoadingBlock,
  PageHeader,
  Pagination,
  Select,
  ShortId,
  Table,
  Td,
  Th,
  cx,
} from '../../components/ui';
import { FilterBar, useListParams } from '../shared';

export function AdminOrdersPage() {
  useDocumentTitle('Orders');
  const { values, page, set } = useListParams(['status', 'attention', 'customer'] as const);
  const query = {
    status: values.status as OrderStatus | '',
    needsAttention: values.attention === '1',
    customerId: values.customer || undefined,
    page,
  };
  const list = useQuery({
    queryKey: ['admin', 'orders', query],
    queryFn: () => admin.orders(query),
    placeholderData: keepPreviousData,
    refetchInterval: 15_000,
  });

  return (
    <>
      <PageHeader title="Orders" description="Every order, newest first. The list refreshes every 15 seconds." />
      <Card>
        <FilterBar>
          <Select value={values.status} onChange={(event) => set({ status: event.target.value })} aria-label="Status" className="w-52">
            <option value="">Any status</option>
            {ORDER_STATUSES.map((status) => (
              <option key={status} value={status}>
                {orderStatusLabel(status)}
              </option>
            ))}
          </Select>
          <Checkbox label="Needs attention" checked={query.needsAttention} onChange={(event) => set({ attention: event.target.checked ? '1' : '' })} />
          {values.customer && (
            <Button size="sm" variant="secondary" onClick={() => set({ customer: '' })}>
              Customer <ShortId id={values.customer} /> <XIcon />
            </Button>
          )}
        </FilterBar>
        {list.isPending ? (
          <LoadingBlock rows={8} />
        ) : list.isError ? (
          <ErrorState error={list.error} onRetry={() => list.refetch()} />
        ) : list.data.items.length === 0 ? (
          <EmptyState icon={<ReceiptIcon />} title="No orders match" description={query.needsAttention ? 'No order is waiting for a person.' : 'Change the filters to see more.'} />
        ) : (
          <div className={cx(list.isPlaceholderData && 'opacity-60')}>
            <Table label="Orders">
              <thead>
                <tr>
                  <Th>Order</Th>
                  <Th>Placed</Th>
                  <Th>Customer</Th>
                  <Th>Status</Th>
                  <Th align="right">Items</Th>
                  <Th align="right">Total</Th>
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
                    <Td className="whitespace-nowrap text-ink-muted">{formatDateTime(order.createdAt)}</Td>
                    <Td>
                      <Link to={`/admin/customers/${order.customerId}`} className="hover:underline">
                        <ShortId id={order.customerId} />
                      </Link>
                    </Td>
                    <Td><OrderStatusBadge status={order.status} /></Td>
                    <Td align="right">{order.itemCount}</Td>
                    <Td align="right">{formatMoney(order.total)}</Td>
                  </tr>
                ))}
              </tbody>
            </Table>
            <Pagination page={list.data.page} totalPages={list.data.totalPages} totalItems={list.data.totalItems} noun="orders" onChange={(next) => set({ page: String(next) })} />
          </div>
        )}
      </Card>
    </>
  );
}
