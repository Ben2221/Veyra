import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link } from 'react-router';
import { admin } from '../../lib/api/endpoints';
import type { NotificationStatus } from '../../lib/api/types';
import { formatDateTime, humanize } from '../../lib/format';
import { useDocumentTitle } from '../../lib/use-document-title';
import { MailIcon } from '../../components/icons';
import { NotificationStatusBadge } from '../../components/status';
import { useToast } from '../../components/toast';
import { Button, Card, EmptyState, ErrorState, FormError, LoadingBlock, PageHeader, Pagination, Select, ShortId, Table, Td, Th, cx } from '../../components/ui';
import { FilterBar, useListParams } from '../shared';

export function NotificationsPage() {
  useDocumentTitle('Emails');
  const { values, page, set } = useListParams(['status'] as const);
  const queryClient = useQueryClient();
  const toast = useToast();
  const list = useQuery({
    queryKey: ['admin', 'notifications', values.status, page],
    queryFn: () => admin.notifications(values.status as NotificationStatus | '', page),
    placeholderData: keepPreviousData,
    refetchInterval: 15_000,
  });
  const retry = useMutation({
    mutationFn: (id: string) => admin.retryNotification(id),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['admin', 'notifications'] });
      toast.success('The email is queued to be sent again.');
    },
  });

  return (
    <>
      <PageHeader
        title="Emails"
        description="Messages to customers about their orders. Failed ones are retried for about three hours, then wait here."
      />
      <Card>
        <FilterBar>
          <Select value={values.status} onChange={(e) => set({ status: e.target.value })} aria-label="Status" className="w-40">
            <option value="">Any status</option>
            <option value="PENDING">Pending</option>
            <option value="SENT">Sent</option>
            <option value="FAILED">Failed</option>
          </Select>
        </FilterBar>
        {retry.isError && <div className="px-5 pt-3"><FormError error={retry.error} /></div>}
        {list.isPending ? (
          <LoadingBlock rows={8} />
        ) : list.isError ? (
          <ErrorState error={list.error} onRetry={() => list.refetch()} />
        ) : list.data.items.length === 0 ? (
          <EmptyState icon={<MailIcon />} title="No emails match" />
        ) : (
          <div className={cx(list.isPlaceholderData && 'opacity-60')}>
            <Table label="Emails">
              <thead>
                <tr>
                  <Th>Email</Th>
                  <Th>Order</Th>
                  <Th>Created</Th>
                  <Th align="right">Attempts</Th>
                  <Th>Status</Th>
                  <Th align="right"><span className="sr-only">Actions</span></Th>
                </tr>
              </thead>
              <tbody>
                {list.data.items.map((item) => (
                  <tr key={item.id} className="hover:bg-subtle/50">
                    <Td className="text-ink">{humanize(item.type)}</Td>
                    <Td>
                      <Link to={`/admin/orders/${item.orderId}`} className="hover:underline">
                        <ShortId id={item.orderId} />
                      </Link>
                    </Td>
                    <Td className="whitespace-nowrap text-ink-muted">{formatDateTime(item.createdAt)}</Td>
                    <Td align="right">{item.attempts}</Td>
                    <Td>
                      <NotificationStatusBadge status={item.status} />
                      {item.lastError && <p className="mt-1 max-w-64 truncate text-xs text-ink-muted" title={item.lastError}>{item.lastError}</p>}
                    </Td>
                    <Td align="right">
                      {item.status !== 'SENT' && (
                        <Button size="sm" onClick={() => retry.mutate(item.id)} loading={retry.isPending && retry.variables === item.id}>
                          Send again
                        </Button>
                      )}
                    </Td>
                  </tr>
                ))}
              </tbody>
            </Table>
            <Pagination page={list.data.page} totalPages={list.data.totalPages} totalItems={list.data.totalItems} noun="emails" onChange={(next) => set({ page: String(next), status: values.status })} />
          </div>
        )}
      </Card>
    </>
  );
}
