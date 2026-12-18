import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { ApiError } from '../../lib/api/client';
import { admin } from '../../lib/api/endpoints';
import type { AdjustmentReason, Warehouse } from '../../lib/api/types';
import { useAuth } from '../../lib/auth';
import { formatDateTime, formatNumber, humanize } from '../../lib/format';
import { useDocumentTitle } from '../../lib/use-document-title';
import { BoxIcon, SearchIcon } from '../../components/icons';
import { useToast } from '../../components/toast';
import {
  Badge,
  Button,
  Card,
  CardHeader,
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

const REASONS: AdjustmentReason[] = ['RECEIVED', 'COUNT_CORRECTION', 'DAMAGED', 'LOST', 'RETURNED'];

export function InventoryPage() {
  useDocumentTitle('Inventory');
  const warehouses = useWarehouses();
  const { values, page, set } = useListParams(['warehouse', 'sku'] as const);
  const warehouseId = values.warehouse || warehouses.data?.[0]?.id || '';
  const { hasRole } = useAuth();

  return (
    <>
      <PageHeader
        title="Inventory"
        description="Stock per warehouse. Reserved units belong to placed orders and cannot be removed or moved."
      />
      <div className="grid gap-6 xl:grid-cols-[1fr_360px]">
        <div className="min-w-0 space-y-6">
          <SkuLookup initial={values.sku} warehouses={warehouses.data} onSearch={(sku) => set({ sku, warehouse: values.warehouse })} />
          <WarehouseStock
            warehouses={warehouses.data}
            warehouseId={warehouseId}
            page={page}
            onWarehouse={(id) => set({ warehouse: id, sku: values.sku })}
            onPage={(next) => set({ page: String(next), warehouse: values.warehouse, sku: values.sku })}
            onSku={(sku) => set({ sku, warehouse: values.warehouse })}
          />
          <Transfers warehouses={warehouses.data} />
        </div>
        <div className="space-y-6">
          {warehouses.data && (hasRole('ADMIN') || hasRole('WAREHOUSE_MANAGER')) && (
            <>
              <AdjustForm warehouses={warehouses.data} defaultWarehouse={warehouseId} defaultSku={values.sku} />
              <TransferForm warehouses={warehouses.data} defaultSku={values.sku} />
            </>
          )}
        </div>
      </div>
    </>
  );
}

function SkuLookup({ initial, warehouses, onSearch }: { initial: string; warehouses: Warehouse[] | undefined; onSearch: (sku: string) => void }) {
  const [text, setText] = useState(initial);
  const stock = useQuery({ queryKey: ['admin', 'stock', initial], queryFn: () => admin.stock(initial), enabled: Boolean(initial), retry: false });
  const submit = (event: FormEvent) => {
    event.preventDefault();
    onSearch(text.trim().toUpperCase());
  };
  const missing = stock.error instanceof ApiError && stock.error.status === 404;

  return (
    <Card>
      <CardHeader title="Find a SKU" description="Totals across warehouses, and where the units are." />
      <form onSubmit={submit} className="flex gap-2 border-b border-line px-5 py-3">
        <div className="relative w-full max-w-sm">
          <SearchIcon className="pointer-events-none absolute top-1/2 left-3 -translate-y-1/2 text-ink-faint" />
          <Input value={text} onChange={(e) => setText(e.target.value)} placeholder="MUG-STONE-BLACK" aria-label="SKU" className="pl-9 font-mono uppercase" />
        </div>
        <Button type="submit" disabled={!text.trim()}>
          Look up
        </Button>
      </form>
      {!initial ? (
        <p className="px-5 py-4 text-sm text-ink-muted">Enter a SKU, or pick one from the warehouse list below.</p>
      ) : stock.isPending ? (
        <LoadingBlock rows={2} />
      ) : missing ? (
        <p className="px-5 py-4 text-sm text-ink-muted">No stock has ever been recorded for <Mono>{initial}</Mono>.</p>
      ) : stock.isError ? (
        <ErrorState error={stock.error} onRetry={() => stock.refetch()} />
      ) : (
        <div>
          <div className="grid grid-cols-3 divide-x divide-line border-b border-line">
            {(['onHand', 'reserved', 'available'] as const).map((key) => (
              <div key={key} className="px-5 py-4">
                <p className="text-[13px] text-ink-muted">{key === 'onHand' ? 'On hand' : humanize(key)}</p>
                <p className="mt-1 text-xl font-semibold text-ink tabular">{formatNumber(stock.data[key])}</p>
              </div>
            ))}
          </div>
          <Table label={`Stock of ${initial}`}>
            <thead>
              <tr>
                <Th>Warehouse</Th>
                <Th align="right">On hand</Th>
                <Th align="right">Reserved</Th>
                <Th align="right">Available</Th>
              </tr>
            </thead>
            <tbody>
              {stock.data.warehouses.map((level) => (
                <tr key={level.id}>
                  <Td>{warehouseLabel(warehouses, level.warehouseId)}</Td>
                  <Td align="right">{level.onHand}</Td>
                  <Td align="right">{level.reserved}</Td>
                  <Td align="right" className={level.available === 0 ? 'text-negative' : undefined}>{level.available}</Td>
                </tr>
              ))}
            </tbody>
          </Table>
        </div>
      )}
    </Card>
  );
}

function WarehouseStock({
  warehouses,
  warehouseId,
  page,
  onWarehouse,
  onPage,
  onSku,
}: {
  warehouses: Warehouse[] | undefined;
  warehouseId: string;
  page: number;
  onWarehouse: (id: string) => void;
  onPage: (page: number) => void;
  onSku: (sku: string) => void;
}) {
  const stock = useQuery({
    queryKey: ['admin', 'warehouse-stock', warehouseId, page],
    queryFn: () => admin.warehouseStock(warehouseId, page),
    enabled: Boolean(warehouseId),
    placeholderData: keepPreviousData,
  });
  return (
    <Card>
      <CardHeader title="Stock by warehouse" />
      <FilterBar>
        <Select value={warehouseId} onChange={(e) => onWarehouse(e.target.value)} aria-label="Warehouse" className="w-60">
          {warehouses?.map((warehouse) => (
            <option key={warehouse.id} value={warehouse.id}>
              {warehouse.code} · {warehouse.name}
            </option>
          ))}
        </Select>
      </FilterBar>
      {!warehouseId || stock.isPending ? (
        <LoadingBlock rows={6} />
      ) : stock.isError ? (
        <ErrorState error={stock.error} onRetry={() => stock.refetch()} />
      ) : stock.data.items.length === 0 ? (
        <EmptyState icon={<BoxIcon />} title="No stock in this warehouse" description="Record a delivery with an adjustment of reason Received." />
      ) : (
        <div className={cx(stock.isPlaceholderData && 'opacity-60')}>
          <Table label="Stock levels">
            <thead>
              <tr>
                <Th>SKU</Th>
                <Th align="right">On hand</Th>
                <Th align="right">Reserved</Th>
                <Th align="right">Available</Th>
                <Th>State</Th>
              </tr>
            </thead>
            <tbody>
              {stock.data.items.map((level) => (
                <tr key={level.id} className="hover:bg-subtle/50">
                  <Td>
                    <button type="button" onClick={() => onSku(level.sku)} className="font-mono text-[13px] text-ink hover:underline">
                      {level.sku}
                    </button>
                  </Td>
                  <Td align="right">{level.onHand}</Td>
                  <Td align="right">{level.reserved}</Td>
                  <Td align="right">{level.available}</Td>
                  <Td>
                    {level.available === 0 ? (
                      <Badge tone="negative">Out</Badge>
                    ) : level.available <= 5 ? (
                      <Badge tone="warning">Low</Badge>
                    ) : (
                      <Badge tone="positive">Healthy</Badge>
                    )}
                  </Td>
                </tr>
              ))}
            </tbody>
          </Table>
          <Pagination page={stock.data.page} totalPages={stock.data.totalPages} totalItems={stock.data.totalItems} noun="SKUs" onChange={onPage} />
        </div>
      )}
    </Card>
  );
}

function useInventoryRefresh() {
  const queryClient = useQueryClient();
  return () => {
    void queryClient.invalidateQueries({ queryKey: ['admin', 'stock'] });
    void queryClient.invalidateQueries({ queryKey: ['admin', 'warehouse-stock'] });
    void queryClient.invalidateQueries({ queryKey: ['admin', 'transfers'] });
    void queryClient.invalidateQueries({ queryKey: ['analytics', 'inventory'] });
  };
}

function AdjustForm({ warehouses, defaultWarehouse, defaultSku }: { warehouses: Warehouse[]; defaultWarehouse: string; defaultSku: string }) {
  const refresh = useInventoryRefresh();
  const toast = useToast();
  const [warehouseId, setWarehouseId] = useState(defaultWarehouse);
  const [sku, setSku] = useState(defaultSku);
  const [delta, setDelta] = useState('');
  const [reason, setReason] = useState<AdjustmentReason>('RECEIVED');
  const quantityDelta = Number(delta);
  const valid = Number.isInteger(quantityDelta) && quantityDelta !== 0 && delta.trim() !== '';
  const adjust = useMutation({
    mutationFn: () => admin.adjust({ warehouseId: warehouseId || defaultWarehouse, sku: sku.trim().toUpperCase(), quantityDelta, reason }),
    onSuccess: (level) => {
      refresh();
      setDelta('');
      toast.success(`${level.sku} now has ${level.onHand} on hand.`);
    },
  });
  return (
    <Card>
      <CardHeader title="Adjust stock" description="Add units with a positive number, remove with a negative one." />
      <form
        className="space-y-3 px-5 py-5"
        onSubmit={(event) => {
          event.preventDefault();
          adjust.mutate();
        }}
      >
        {adjust.isError && <FormError error={adjust.error} />}
        <Field label="Warehouse">
          {(props) => (
            <Select {...props} value={warehouseId || defaultWarehouse} onChange={(e) => setWarehouseId(e.target.value)}>
              {warehouses.map((warehouse) => (
                <option key={warehouse.id} value={warehouse.id}>
                  {warehouse.code} · {warehouse.name}
                </option>
              ))}
            </Select>
          )}
        </Field>
        <Field label="SKU">
          {(props) => <Input {...props} className="font-mono uppercase" value={sku} onChange={(e) => setSku(e.target.value)} />}
        </Field>
        <div className="grid grid-cols-2 gap-3">
          <Field label="Change">
            {(props) => <Input {...props} inputMode="numeric" placeholder="+24 or -2" value={delta} onChange={(e) => setDelta(e.target.value.replace('+', ''))} />}
          </Field>
          <Field label="Reason">
            {(props) => (
              <Select {...props} value={reason} onChange={(e) => setReason(e.target.value as AdjustmentReason)}>
                {REASONS.map((value) => (
                  <option key={value} value={value}>
                    {humanize(value)}
                  </option>
                ))}
              </Select>
            )}
          </Field>
        </div>
        <Button type="submit" variant="primary" className="w-full" loading={adjust.isPending} disabled={!valid || !sku.trim()}>
          Record adjustment
        </Button>
      </form>
    </Card>
  );
}

function TransferForm({ warehouses, defaultSku }: { warehouses: Warehouse[]; defaultSku: string }) {
  const refresh = useInventoryRefresh();
  const toast = useToast();
  const [source, setSource] = useState(warehouses[0]?.id ?? '');
  const [target, setTarget] = useState(warehouses[1]?.id ?? '');
  const [sku, setSku] = useState(defaultSku);
  const [quantity, setQuantity] = useState('');
  const amount = Number(quantity);
  const valid = Number.isInteger(amount) && amount > 0 && source !== target && sku.trim() !== '';
  const transfer = useMutation({
    mutationFn: () => admin.transfer({ sourceWarehouseId: source, targetWarehouseId: target, sku: sku.trim().toUpperCase(), quantity: amount }),
    onSuccess: (created) => {
      refresh();
      setQuantity('');
      toast.success(`${created.quantity} × ${created.sku} dispatched.`);
    },
  });
  if (warehouses.length < 2) return null;
  const select = (value: string, onChange: (value: string) => void) => (props: object) => (
    <Select {...props} value={value} onChange={(e) => onChange(e.target.value)}>
      {warehouses.map((warehouse) => (
        <option key={warehouse.id} value={warehouse.id}>
          {warehouse.code}
        </option>
      ))}
    </Select>
  );
  return (
    <Card>
      <CardHeader title="Transfer stock" description="Units leave the source at once and arrive when received." />
      <form
        className="space-y-3 px-5 py-5"
        onSubmit={(event) => {
          event.preventDefault();
          transfer.mutate();
        }}
      >
        {transfer.isError && <FormError error={transfer.error} />}
        <div className="grid grid-cols-2 gap-3">
          <Field label="From">{select(source, setSource)}</Field>
          <Field label="To" error={source === target ? 'Choose another warehouse.' : undefined}>
            {select(target, setTarget)}
          </Field>
        </div>
        <div className="grid grid-cols-[1fr_96px] gap-3">
          <Field label="SKU">
            {(props) => <Input {...props} className="font-mono uppercase" value={sku} onChange={(e) => setSku(e.target.value)} />}
          </Field>
          <Field label="Units">
            {(props) => <Input {...props} inputMode="numeric" value={quantity} onChange={(e) => setQuantity(e.target.value)} />}
          </Field>
        </div>
        <Button type="submit" className="w-full" loading={transfer.isPending} disabled={!valid}>
          Dispatch transfer
        </Button>
      </form>
    </Card>
  );
}

function Transfers({ warehouses }: { warehouses: Warehouse[] | undefined }) {
  const [status, setStatus] = useState<'IN_TRANSIT' | 'RECEIVED' | ''>('IN_TRANSIT');
  const [page, setPage] = useState(0);
  const refresh = useInventoryRefresh();
  const toast = useToast();
  const list = useQuery({
    queryKey: ['admin', 'transfers', status, page],
    queryFn: () => admin.transfers(status, page),
    placeholderData: keepPreviousData,
  });
  const receive = useMutation({
    mutationFn: (id: string) => admin.receiveTransfer(id),
    onSuccess: (transfer) => {
      refresh();
      toast.success(`${transfer.quantity} × ${transfer.sku} received at ${warehouseLabel(warehouses, transfer.targetWarehouseId)}.`);
    },
  });
  return (
    <Card>
      <CardHeader title="Transfers" />
      <FilterBar>
        <Select value={status} onChange={(e) => { setStatus(e.target.value as typeof status); setPage(0); }} aria-label="Transfer status" className="w-40">
          <option value="IN_TRANSIT">In transit</option>
          <option value="RECEIVED">Received</option>
          <option value="">All</option>
        </Select>
      </FilterBar>
      {receive.isError && <div className="px-5 pt-3"><FormError error={receive.error} /></div>}
      {list.isPending ? (
        <LoadingBlock rows={3} />
      ) : list.isError ? (
        <ErrorState error={list.error} onRetry={() => list.refetch()} />
      ) : list.data.items.length === 0 ? (
        <EmptyState title={status === 'IN_TRANSIT' ? 'Nothing in transit' : 'No transfers'} />
      ) : (
        <>
          <Table label="Transfers">
            <thead>
              <tr>
                <Th>SKU</Th>
                <Th>Route</Th>
                <Th align="right">Units</Th>
                <Th>Dispatched</Th>
                <Th align="right"><span className="sr-only">Actions</span></Th>
              </tr>
            </thead>
            <tbody>
              {list.data.items.map((transfer) => (
                <tr key={transfer.id}>
                  <Td><Mono>{transfer.sku}</Mono></Td>
                  <Td>
                    {warehouseLabel(warehouses, transfer.sourceWarehouseId)} → {warehouseLabel(warehouses, transfer.targetWarehouseId)}
                  </Td>
                  <Td align="right">{transfer.quantity}</Td>
                  <Td className="whitespace-nowrap text-ink-muted">{formatDateTime(transfer.dispatchedAt)}</Td>
                  <Td align="right">
                    {transfer.status === 'IN_TRANSIT' ? (
                      <Button size="sm" onClick={() => receive.mutate(transfer.id)} loading={receive.isPending && receive.variables === transfer.id}>
                        Receive
                      </Button>
                    ) : (
                      <span className="text-[13px] text-ink-muted">Received {formatDateTime(transfer.receivedAt)}</span>
                    )}
                  </Td>
                </tr>
              ))}
            </tbody>
          </Table>
          <Pagination page={list.data.page} totalPages={list.data.totalPages} totalItems={list.data.totalItems} noun="transfers" onChange={setPage} />
        </>
      )}
    </Card>
  );
}
