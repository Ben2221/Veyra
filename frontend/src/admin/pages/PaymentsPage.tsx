import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Link } from 'react-router';
import { admin } from '../../lib/api/endpoints';
import type { PaymentStatus } from '../../lib/api/types';
import { formatDateTime, formatMoney, humanize } from '../../lib/format';
import { useDocumentTitle } from '../../lib/use-document-title';
import { CardIcon } from '../../components/icons';
import { PaymentStatusBadge } from '../../components/status';
import { Card, EmptyState, ErrorState, LoadingBlock, Mono, PageHeader, Pagination, Select, ShortId, Table, Td, Th, cx } from '../../components/ui';
import { FilterBar, useListParams } from '../shared';

export function PaymentsPage() {
  useDocumentTitle('Payments');
  const { values, page, set } = useListParams(['status'] as const);
  const list = useQuery({
    queryKey: ['admin', 'payments', values.status, page],
    queryFn: () => admin.payments(values.status as PaymentStatus | '', page),
    placeholderData: keepPreviousData,
    refetchInterval: 15_000,
  });

  return (
    <>
      <PageHeader title="Payments" description="One payment per order, as the provider reported it. Veyra never sees card details." />
      <Card>
        <FilterBar>
          <Select value={values.status} onChange={(e) => set({ status: e.target.value })} aria-label="Status" className="w-44">
            <option value="">Any status</option>
            <option value="OPEN">Open</option>
            <option value="SUCCEEDED">Succeeded</option>
            <option value="FAILED">Failed</option>
            <option value="REQUESTED">Requested</option>
          </Select>
        </FilterBar>
        {list.isPending ? (
          <LoadingBlock rows={8} />
        ) : list.isError ? (
          <ErrorState error={list.error} onRetry={() => list.refetch()} />
        ) : list.data.items.length === 0 ? (
          <EmptyState icon={<CardIcon />} title="No payments match" />
        ) : (
          <div className={cx(list.isPlaceholderData && 'opacity-60')}>
            <Table label="Payments">
              <thead>
                <tr>
                  <Th>Payment</Th>
                  <Th>Order</Th>
                  <Th>Created</Th>
                  <Th>Provider</Th>
                  <Th>Status</Th>
                  <Th>Paid</Th>
                  <Th align="right">Amount</Th>
                </tr>
              </thead>
              <tbody>
                {list.data.items.map((payment) => (
                  <tr key={payment.id} className="hover:bg-subtle/50">
                    <Td><ShortId id={payment.id} /></Td>
                    <Td>
                      <Link to={`/admin/orders/${payment.orderId}`} className="hover:underline">
                        <ShortId id={payment.orderId} />
                      </Link>
                    </Td>
                    <Td className="whitespace-nowrap text-ink-muted">{formatDateTime(payment.createdAt)}</Td>
                    <Td>
                      <p className="text-ink">{humanize(payment.provider)}</p>
                      {payment.providerPaymentId && <Mono className="text-xs text-ink-faint">{payment.providerPaymentId.slice(0, 18)}</Mono>}
                    </Td>
                    <Td>
                      <PaymentStatusBadge status={payment.status} />
                      {payment.failureReason && <p className="mt-1 text-xs text-ink-muted">{humanize(payment.failureReason)}</p>}
                    </Td>
                    <Td className="whitespace-nowrap text-ink-muted">{formatDateTime(payment.paidAt)}</Td>
                    <Td align="right">{formatMoney(payment.amount)}</Td>
                  </tr>
                ))}
              </tbody>
            </Table>
            <Pagination page={list.data.page} totalPages={list.data.totalPages} totalItems={list.data.totalItems} noun="payments" onChange={(next) => set({ page: String(next), status: values.status })} />
          </div>
        )}
      </Card>
    </>
  );
}
