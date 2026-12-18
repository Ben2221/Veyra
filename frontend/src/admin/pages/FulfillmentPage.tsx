import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { Link } from 'react-router';
import { admin } from '../../lib/api/endpoints';
import type { FulfillmentDetail, FulfillmentStatus } from '../../lib/api/types';
import { useAuth } from '../../lib/auth';
import { formatDateTime, formatRelative, humanize } from '../../lib/format';
import { useDocumentTitle } from '../../lib/use-document-title';
import { TruckIcon, XIcon } from '../../components/icons';
import { FulfillmentStatusBadge } from '../../components/status';
import { useToast } from '../../components/toast';
import {
  Button,
  Card,
  CardHeader,
  DescriptionList,
  EmptyState,
  ErrorState,
  Field,
  FormError,
  Input,
  LoadingBlock,
  Mono,
  PageHeader,
  Pagination,
  Select,
  Table,
  Td,
  Th,
  cx,
} from '../../components/ui';
import { FilterBar, useListParams, useWarehouses, warehouseLabel } from '../shared';

const STATUSES: FulfillmentStatus[] = ['ASSIGNED', 'PICKING', 'PACKED', 'SHIPPED', 'DELIVERED', 'CANCELLED'];

export function FulfillmentPage() {
  useDocumentTitle('Fulfillment');
  const { values, page, set } = useListParams(['warehouse', 'status', 'open'] as const);
  const warehouses = useWarehouses();
  const query = { warehouseId: values.warehouse || undefined, status: values.status as FulfillmentStatus | '', page };
  const list = useQuery({
    queryKey: ['admin', 'fulfillments', query],
    queryFn: () => admin.fulfillments(query),
    placeholderData: keepPreviousData,
    refetchInterval: 15_000,
  });

  return (
    <>
      <PageHeader title="Fulfillment" description="Orders sent to a warehouse, from picking to delivery. Steps must happen in order." />
      <div className={cx('grid gap-6', values.open && 'xl:grid-cols-[1fr_420px]')}>
        <Card className="min-w-0">
          <FilterBar>
            <Select value={values.warehouse} onChange={(e) => set({ warehouse: e.target.value, open: values.open })} aria-label="Warehouse" className="w-48">
              <option value="">All warehouses</option>
              {warehouses.data?.map((warehouse) => (
                <option key={warehouse.id} value={warehouse.id}>
                  {warehouse.code} · {warehouse.name}
                </option>
              ))}
            </Select>
            <Select value={values.status} onChange={(e) => set({ status: e.target.value, open: values.open })} aria-label="Status" className="w-40">
              <option value="">Any status</option>
              {STATUSES.map((status) => (
                <option key={status} value={status}>
                  {humanize(status)}
                </option>
              ))}
            </Select>
          </FilterBar>
          {list.isPending ? (
            <LoadingBlock rows={8} />
          ) : list.isError ? (
            <ErrorState error={list.error} onRetry={() => list.refetch()} />
          ) : list.data.items.length === 0 ? (
            <EmptyState icon={<TruckIcon />} title="Nothing here" description="Paid orders appear here when a warehouse is assigned to them." />
          ) : (
            <div className={cx(list.isPlaceholderData && 'opacity-60')}>
              <Table label="Fulfillment orders">
                <thead>
                  <tr>
                    <Th>Order</Th>
                    <Th>Warehouse</Th>
                    <Th>Received</Th>
                    <Th align="right">Items</Th>
                    <Th>Status</Th>
                  </tr>
                </thead>
                <tbody>
                  {list.data.items.map((item) => (
                    <tr key={item.id} className={cx('cursor-pointer', values.open === item.id ? 'bg-accent-soft/60' : 'hover:bg-subtle/50')} onClick={() => set({ open: item.id, page: String(page), warehouse: values.warehouse, status: values.status })}>
                      <Td>
                        <button type="button" className="whitespace-nowrap font-mono text-[13px] font-medium text-ink hover:underline" onClick={() => set({ open: item.id, page: String(page), warehouse: values.warehouse, status: values.status })}>
                          {item.orderNumber}
                        </button>
                      </Td>
                      <Td>{warehouseLabel(warehouses.data, item.warehouseId)}</Td>
                      <Td className="text-ink-muted">{formatRelative(item.createdAt)}</Td>
                      <Td align="right">{item.itemCount}</Td>
                      <Td><FulfillmentStatusBadge status={item.status} /></Td>
                    </tr>
                  ))}
                </tbody>
              </Table>
              <Pagination page={list.data.page} totalPages={list.data.totalPages} totalItems={list.data.totalItems} noun="orders" onChange={(next) => set({ page: String(next), warehouse: values.warehouse, status: values.status })} />
            </div>
          )}
        </Card>
        {values.open && <FulfillmentPanel key={values.open} id={values.open} onClose={() => set({ open: '', page: String(page), warehouse: values.warehouse, status: values.status })} />}
      </div>
    </>
  );
}

const NEXT_STEP: Partial<Record<FulfillmentStatus, { step: 'pick' | 'pack' | 'deliver'; label: string }>> = {
  ASSIGNED: { step: 'pick', label: 'Start picking' },
  PICKING: { step: 'pack', label: 'Mark as packed' },
  SHIPPED: { step: 'deliver', label: 'Mark as delivered' },
};

function FulfillmentPanel({ id, onClose }: { id: string; onClose: () => void }) {
  const queryClient = useQueryClient();
  const toast = useToast();
  const warehouses = useWarehouses();
  const { hasRole } = useAuth();
  const detail = useQuery({ queryKey: ['admin', 'fulfillment', id], queryFn: () => admin.fulfillment(id) });
  const onDone = (updated: FulfillmentDetail, message: string) => {
    queryClient.setQueryData(['admin', 'fulfillment', id], updated);
    void queryClient.invalidateQueries({ queryKey: ['admin', 'fulfillments'] });
    void queryClient.invalidateQueries({ queryKey: ['admin', 'fulfillment', 'counts'] });
    toast.success(message);
  };
  const advance = useMutation({
    mutationFn: (step: 'pick' | 'pack' | 'deliver') => admin.advanceFulfillment(id, step),
    onSuccess: (updated) => onDone(updated, `Order ${updated.orderNumber} is now ${humanize(updated.status).toLowerCase()}.`),
  });

  return (
    <Card className="h-fit xl:sticky xl:top-20">
      <CardHeader
        title={detail.data ? <span className="font-mono">{detail.data.orderNumber}</span> : 'Order'}
        description={detail.data ? `${warehouseLabel(warehouses.data, detail.data.warehouseId)} · received ${formatDateTime(detail.data.createdAt)}` : undefined}
        actions={
          <button type="button" onClick={onClose} aria-label="Close" className="grid size-8 place-items-center rounded-md text-ink-muted hover:bg-subtle">
            <XIcon />
          </button>
        }
      />
      {detail.isPending ? (
        <LoadingBlock />
      ) : detail.isError ? (
        <ErrorState error={detail.error} onRetry={() => detail.refetch()} />
      ) : (
        <div className="space-y-5 px-5 py-5">
          <div className="flex items-center justify-between">
            <FulfillmentStatusBadge status={detail.data.status} />
            {hasRole('ADMIN') && (
              <Link to={`/admin/orders/${detail.data.orderId}`} className="text-[13px] text-accent hover:underline">
                Open order
              </Link>
            )}
          </div>
          <div>
            <p className="mb-2 text-[13px] font-medium text-ink">Pick list</p>
            <ul className="divide-y divide-line rounded-lg border border-line text-sm">
              {detail.data.lines.map((line) => (
                <li key={line.sku} className="flex justify-between px-3 py-2">
                  <Mono>{line.sku}</Mono>
                  <span className="tabular">× {line.quantity}</span>
                </li>
              ))}
            </ul>
          </div>
          <DescriptionList
            items={[
              [
                'Ship to',
                <address key="a" className="not-italic">
                  {detail.data.recipient}
                  <br />
                  {detail.data.address.line1}
                  {detail.data.address.line2 ? `, ${detail.data.address.line2}` : ''}
                  <br />
                  {detail.data.address.postalCode} {detail.data.address.city}, {detail.data.address.countryCode}
                </address>,
              ],
              ['Picking started', formatDateTime(detail.data.startedAt)],
              ['Packed', formatDateTime(detail.data.packedAt)],
              ['Shipment', detail.data.shipment ? `${detail.data.shipment.carrier} · ${detail.data.shipment.trackingNumber}` : '—'],
              ['Delivered', formatDateTime(detail.data.shipment?.deliveredAt)],
            ]}
          />
          {advance.isError && <FormError error={advance.error} />}
          {NEXT_STEP[detail.data.status] && (
            <Button variant="primary" className="w-full" loading={advance.isPending} onClick={() => advance.mutate(NEXT_STEP[detail.data.status]!.step)}>
              {NEXT_STEP[detail.data.status]!.label}
            </Button>
          )}
          {detail.data.status === 'PACKED' && <ShipForm id={id} onShipped={(updated) => onDone(updated, `Order ${updated.orderNumber} shipped.`)} />}
          {detail.data.status === 'CANCELLED' && <p className="text-sm text-ink-muted">The customer cancelled before shipping. Return the items to the shelf.</p>}
        </div>
      )}
    </Card>
  );
}

function ShipForm({ id, onShipped }: { id: string; onShipped: (updated: FulfillmentDetail) => void }) {
  const [carrier, setCarrier] = useState('');
  const [tracking, setTracking] = useState('');
  const ship = useMutation({ mutationFn: () => admin.ship(id, carrier.trim(), tracking.trim()), onSuccess: onShipped });
  const submit = (event: FormEvent) => {
    event.preventDefault();
    ship.mutate();
  };
  return (
    <form onSubmit={submit} className="space-y-3 rounded-lg border border-line bg-subtle/50 p-4">
      <p className="text-[13px] font-medium text-ink">Hand over to the carrier</p>
      {ship.isError && <FormError error={ship.error} />}
      <Field label="Carrier">
        {(props) => <Input {...props} list="carriers" maxLength={100} value={carrier} onChange={(e) => setCarrier(e.target.value)} />}
      </Field>
      <datalist id="carriers">
        <option value="UPS" />
        <option value="FedEx" />
        <option value="DHL" />
        <option value="USPS" />
      </datalist>
      <Field label="Tracking number">
        {(props) => <Input {...props} className="font-mono" maxLength={100} value={tracking} onChange={(e) => setTracking(e.target.value)} />}
      </Field>
      <Button type="submit" variant="primary" className="w-full" loading={ship.isPending} disabled={!carrier.trim() || !tracking.trim()}>
        Mark as shipped
      </Button>
    </form>
  );
}
