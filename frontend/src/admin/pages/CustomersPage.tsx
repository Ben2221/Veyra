import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { Link } from 'react-router';
import { admin } from '../../lib/api/endpoints';
import { formatDate, humanize } from '../../lib/format';
import { useDocumentTitle } from '../../lib/use-document-title';
import { SearchIcon, UsersIcon } from '../../components/icons';
import { Badge, Card, EmptyState, ErrorState, Input, LoadingBlock, PageHeader, Pagination, Table, Td, Th, cx } from '../../components/ui';
import { FilterBar, useListParams } from '../shared';

export function CustomersPage() {
  useDocumentTitle('Customers');
  const { values, page, set } = useListParams(['search'] as const);
  const [text, setText] = useState(values.search);
  useEffect(() => {
    const timer = window.setTimeout(() => {
      if (text.trim() !== values.search) set({ search: text.trim() });
    }, 300);
    return () => window.clearTimeout(timer);
  }, [text]); // eslint-disable-line react-hooks/exhaustive-deps

  const list = useQuery({
    queryKey: ['admin', 'customers', values.search, page],
    queryFn: () => admin.customers(values.search, page),
    placeholderData: keepPreviousData,
  });

  return (
    <>
      <PageHeader title="Customers" description="Accounts that can sign in to the shop." />
      <Card>
        <FilterBar>
          <div className="relative w-full max-w-sm">
            <SearchIcon className="pointer-events-none absolute top-1/2 left-3 -translate-y-1/2 text-ink-faint" />
            <Input value={text} onChange={(e) => setText(e.target.value)} placeholder="Search by name or email" aria-label="Search customers" className="pl-9" maxLength={100} />
          </div>
        </FilterBar>
        {list.isPending ? (
          <LoadingBlock rows={8} />
        ) : list.isError ? (
          <ErrorState error={list.error} onRetry={() => list.refetch()} />
        ) : list.data.items.length === 0 ? (
          <EmptyState icon={<UsersIcon />} title="No customers match" />
        ) : (
          <div className={cx(list.isPlaceholderData && 'opacity-60')}>
            <Table label="Customers">
              <thead>
                <tr>
                  <Th>Name</Th>
                  <Th>Email</Th>
                  <Th>Roles</Th>
                  <Th>Joined</Th>
                </tr>
              </thead>
              <tbody>
                {list.data.items.map((customer) => (
                  <tr key={customer.id} className="hover:bg-subtle/50">
                    <Td>
                      <Link to={`/admin/customers/${customer.id}`} className="font-medium text-ink hover:underline">
                        {customer.fullName}
                      </Link>
                    </Td>
                    <Td className="text-ink-muted">{customer.email}</Td>
                    <Td>
                      <div className="flex gap-1">
                        {customer.roles.map((role) => (
                          <Badge key={role} tone={role === 'CUSTOMER' ? 'neutral' : 'accent'}>
                            {humanize(role)}
                          </Badge>
                        ))}
                      </div>
                    </Td>
                    <Td className="text-ink-muted">{formatDate(customer.createdAt)}</Td>
                  </tr>
                ))}
              </tbody>
            </Table>
            <Pagination page={list.data.page} totalPages={list.data.totalPages} totalItems={list.data.totalItems} noun="customers" onChange={(next) => set({ page: String(next), search: values.search })} />
          </div>
        )}
      </Card>
    </>
  );
}
