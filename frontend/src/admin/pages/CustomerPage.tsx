import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { admin } from '../../lib/api/endpoints';
import type { Account, Role } from '../../lib/api/types';
import { useAuth } from '../../lib/auth';
import { formatDate, formatDateTime, formatMoney, humanize } from '../../lib/format';
import { useDocumentTitle } from '../../lib/use-document-title';
import { OrderStatusBadge } from '../../components/status';
import { useToast } from '../../components/toast';
import {
  Button,
  Card,
  CardHeader,
  Checkbox,
  DescriptionList,
  EmptyState,
  ErrorState,
  FormError,
  LoadingBlock,
  PageHeader,
  Pagination,
  ShortId,
  Table,
  Td,
  Th,
} from '../../components/ui';

const ROLES: { role: Role; text: string }[] = [
  { role: 'CUSTOMER', text: 'Shops and follows their own orders' },
  { role: 'WAREHOUSE_MANAGER', text: 'Works the fulfillment queue, inventory and warehouses' },
  { role: 'ADMIN', text: 'Everything, including money and accounts' },
];

export function CustomerPage() {
  const { id = '' } = useParams();
  const customer = useQuery({ queryKey: ['admin', 'customer', id], queryFn: () => admin.customer(id) });
  useDocumentTitle(customer.data?.fullName ?? 'Customer');

  if (customer.isPending) return <Card><LoadingBlock /></Card>;
  if (customer.isError) return <Card><ErrorState error={customer.error} onRetry={() => customer.refetch()} /></Card>;
  return <CustomerView customer={customer.data} />;
}

function CustomerView({ customer }: { customer: Account }) {
  const [page, setPage] = useState(0);
  const orders = useQuery({
    queryKey: ['admin', 'orders', { customerId: customer.id, page }],
    queryFn: () => admin.orders({ customerId: customer.id, page }),
  });

  return (
    <>
      <PageHeader
        eyebrow={<Link to="/admin/customers" className="hover:text-ink">Customers</Link>}
        title={customer.fullName}
        description={customer.email}
      />
      <div className="grid gap-6 xl:grid-cols-[1fr_360px]">
        <Card className="min-w-0">
          <CardHeader title="Orders" />
          {orders.isPending ? (
            <LoadingBlock />
          ) : orders.isError ? (
            <ErrorState error={orders.error} onRetry={() => orders.refetch()} />
          ) : orders.data.items.length === 0 ? (
            <EmptyState title="No orders yet" />
          ) : (
            <>
              <Table label="Orders">
                <thead>
                  <tr>
                    <Th>Order</Th>
                    <Th>Placed</Th>
                    <Th>Status</Th>
                    <Th align="right">Total</Th>
                  </tr>
                </thead>
                <tbody>
                  {orders.data.items.map((order) => (
                    <tr key={order.id} className="hover:bg-subtle/50">
                      <Td>
                        <Link to={`/admin/orders/${order.id}`} className="whitespace-nowrap font-mono text-[13px] font-medium text-ink hover:underline">
                          {order.orderNumber}
                        </Link>
                      </Td>
                      <Td className="text-ink-muted">{formatDateTime(order.createdAt)}</Td>
                      <Td><OrderStatusBadge status={order.status} /></Td>
                      <Td align="right">{formatMoney(order.total)}</Td>
                    </tr>
                  ))}
                </tbody>
              </Table>
              <Pagination page={orders.data.page} totalPages={orders.data.totalPages} totalItems={orders.data.totalItems} noun="orders" onChange={setPage} />
            </>
          )}
        </Card>
        <div className="space-y-6">
          <Card>
            <CardHeader title="Account" />
            <div className="px-5 py-4">
              <DescriptionList
                items={[
                  ['ID', <ShortId key="id" id={customer.id} />],
                  ['Joined', formatDate(customer.createdAt)],
                  ['Roles', customer.roles.map(humanize).join(', ')],
                ]}
              />
            </div>
          </Card>
          <RolesForm customer={customer} />
        </div>
      </div>
    </>
  );
}

function RolesForm({ customer }: { customer: Account }) {
  const queryClient = useQueryClient();
  const toast = useToast();
  const { session } = useAuth();
  const [roles, setRoles] = useState<Role[]>(customer.roles);
  const isSelf = session.status === 'signed-in' && session.userId === customer.id;
  const save = useMutation({
    mutationFn: () => admin.setRoles(customer.id, roles),
    onSuccess: (updated) => {
      queryClient.setQueryData(['admin', 'customer', customer.id], updated);
      void queryClient.invalidateQueries({ queryKey: ['admin', 'customers'] });
      toast.success('Roles saved. They apply from the next sign-in or token refresh.');
    },
  });
  const changed = [...roles].sort().join() !== [...customer.roles].sort().join();
  return (
    <Card>
      <CardHeader title="Roles" description="Changes apply within ten minutes, when the person's access token is renewed." />
      <div className="space-y-3 px-5 py-5">
        {save.isError && <FormError error={save.error} />}
        {ROLES.map(({ role, text }) => (
          <div key={role}>
            <Checkbox
              label={humanize(role)}
              checked={roles.includes(role)}
              disabled={isSelf && role === 'ADMIN'}
              onChange={(event) => setRoles((current) => (event.target.checked ? [...current, role] : current.filter((r) => r !== role)))}
            />
            <p className="ml-6 text-[13px] text-ink-muted">{text}</p>
          </div>
        ))}
        {isSelf && <p className="text-[13px] text-ink-muted">You cannot remove your own administrator role.</p>}
        <Button variant="primary" className="w-full" onClick={() => save.mutate()} loading={save.isPending} disabled={!changed || roles.length === 0}>
          Save roles
        </Button>
      </div>
    </Card>
  );
}
