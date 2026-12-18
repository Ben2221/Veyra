import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Link, useSearchParams } from 'react-router';
import { orders } from '../../lib/api/endpoints';
import { formatDate, formatMoney } from '../../lib/format';
import { useDocumentTitle } from '../../lib/use-document-title';
import { ChevronRightIcon, ReceiptIcon } from '../../components/icons';
import { OrderStatusBadge } from '../../components/status';
import { ButtonLink, EmptyState, ErrorState, LoadingBlock, Pagination } from '../../components/ui';
import { AccountTabs } from '../AccountTabs';

export function OrdersPage() {
  useDocumentTitle('Your orders');
  const [params, setParams] = useSearchParams();
  const page = Math.max(0, Number(params.get('page') ?? '0') || 0);
  const list = useQuery({
    queryKey: ['orders', page],
    queryFn: () => orders.list(page),
    placeholderData: keepPreviousData,
  });

  return (
    <div className="mx-auto max-w-4xl px-4 py-10 sm:px-6">
      <h1 className="text-3xl font-semibold tracking-tight text-ink">Your account</h1>
      <AccountTabs />
      <div className="mt-6 rounded-xl border border-line bg-surface">
        {list.isPending ? (
          <LoadingBlock label="Loading your orders" />
        ) : list.isError ? (
          <ErrorState error={list.error} onRetry={() => list.refetch()} />
        ) : list.data.items.length === 0 ? (
          <EmptyState
            icon={<ReceiptIcon />}
            title="No orders yet"
            description="When you place an order, you can follow it here."
            action={<ButtonLink to="/products" variant="primary">Start shopping</ButtonLink>}
          />
        ) : (
          <>
            <ul className="divide-y divide-line">
              {list.data.items.map((order) => (
                <li key={order.id}>
                  <Link
                    to={`/account/orders/${order.id}`}
                    className="flex items-center gap-4 px-5 py-4 transition-colors hover:bg-subtle/60"
                  >
                    <div className="min-w-0 flex-1">
                      <p className="font-mono text-sm font-medium text-ink">{order.orderNumber}</p>
                      <p className="mt-0.5 text-[13px] text-ink-muted">
                        {formatDate(order.createdAt)} · {order.itemCount} {order.itemCount === 1 ? 'item' : 'items'}
                      </p>
                    </div>
                    <OrderStatusBadge status={order.status} />
                    <p className="w-24 text-right text-sm text-ink tabular">{formatMoney(order.total)}</p>
                    <ChevronRightIcon className="text-ink-faint" />
                  </Link>
                </li>
              ))}
            </ul>
            <div className="border-t border-line">
              <Pagination
                page={list.data.page}
                totalPages={list.data.totalPages}
                totalItems={list.data.totalItems}
                noun="orders"
                onChange={(next) => setParams({ page: String(next) })}
              />
            </div>
          </>
        )}
      </div>
    </div>
  );
}
