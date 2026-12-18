import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { ApiError } from '../../lib/api/client';
import { admin } from '../../lib/api/endpoints';
import type { Warehouse, WarehouseAddress } from '../../lib/api/types';
import { useAuth } from '../../lib/auth';
import { useDocumentTitle } from '../../lib/use-document-title';
import { BuildingIcon, PlusIcon } from '../../components/icons';
import { useToast } from '../../components/toast';
import {
  Alert,
  Badge,
  Button,
  Card,
  CardHeader,
  Checkbox,
  EmptyState,
  ErrorState,
  Field,
  FormError,
  Input,
  LoadingBlock,
  PageHeader,
  Table,
  Td,
  Th,
} from '../../components/ui';
import { useWarehouses } from '../shared';

export function WarehousesPage() {
  useDocumentTitle('Warehouses');
  const warehouses = useWarehouses();
  const { hasRole } = useAuth();
  const canEdit = hasRole('ADMIN');
  const [editing, setEditing] = useState<Warehouse | 'new' | null>(null);

  return (
    <>
      <PageHeader
        title="Warehouses"
        description="A new order goes to an active warehouse that holds every item: the one with most spare capacity today, then the lowest priority number."
        actions={
          canEdit && (
            <Button variant="primary" onClick={() => setEditing('new')}>
              <PlusIcon /> New warehouse
            </Button>
          )
        }
      />
      <div className="grid gap-6 xl:grid-cols-[1fr_380px]">
        <Card className="min-w-0">
          {warehouses.isPending ? (
            <LoadingBlock />
          ) : warehouses.isError ? (
            <ErrorState error={warehouses.error} onRetry={() => warehouses.refetch()} />
          ) : warehouses.data.length === 0 ? (
            <EmptyState icon={<BuildingIcon />} title="No warehouses" />
          ) : (
            <Table label="Warehouses">
              <thead>
                <tr>
                  <Th>Warehouse</Th>
                  <Th>Location</Th>
                  <Th align="right">Priority</Th>
                  <Th align="right">Open orders</Th>
                  <Th align="right">Daily capacity</Th>
                  <Th>State</Th>
                  {canEdit && <Th align="right"><span className="sr-only">Actions</span></Th>}
                </tr>
              </thead>
              <tbody>
                {[...warehouses.data].sort((a, b) => a.priority - b.priority).map((warehouse) => (
                  <tr key={warehouse.id} className="hover:bg-subtle/50">
                    <Td>
                      <p className="font-medium text-ink">{warehouse.code}</p>
                      <p className="text-xs text-ink-muted">{warehouse.name}</p>
                    </Td>
                    <Td className="text-ink-muted">
                      {warehouse.address.city}, {warehouse.address.countryCode}
                    </Td>
                    <Td align="right">{warehouse.priority}</Td>
                    <Td align="right">{warehouse.openOrders}</Td>
                    <Td align="right">{warehouse.dailyCapacity}</Td>
                    <Td>{warehouse.active ? <Badge tone="positive">Active</Badge> : <Badge>Inactive</Badge>}</Td>
                    {canEdit && (
                      <Td align="right">
                        <Button size="sm" variant="ghost" onClick={() => setEditing(warehouse)}>
                          Edit
                        </Button>
                      </Td>
                    )}
                  </tr>
                ))}
              </tbody>
            </Table>
          )}
        </Card>
        {canEdit && editing && (
          <WarehouseForm key={editing === 'new' ? 'new' : `${editing.id}-${editing.version}`} warehouse={editing === 'new' ? null : editing} onDone={() => setEditing(null)} />
        )}
      </div>
    </>
  );
}

const emptyAddress: WarehouseAddress = { line1: '', line2: '', city: '', region: '', postalCode: '', countryCode: 'US' };

function WarehouseForm({ warehouse, onDone }: { warehouse: Warehouse | null; onDone: () => void }) {
  const queryClient = useQueryClient();
  const toast = useToast();
  const [code, setCode] = useState(warehouse?.code ?? '');
  const [name, setName] = useState(warehouse?.name ?? '');
  const [address, setAddress] = useState<WarehouseAddress>(warehouse?.address ?? emptyAddress);
  const [active, setActive] = useState(warehouse?.active ?? true);
  const [priority, setPriority] = useState(String(warehouse?.priority ?? 10));
  const [capacity, setCapacity] = useState(String(warehouse?.dailyCapacity ?? 100));

  const save = useMutation({
    mutationFn: () => {
      const details = {
        name: name.trim(),
        address: { ...address, line2: address.line2 || null, region: address.region || null, countryCode: address.countryCode.toUpperCase() },
        active,
        priority: Number(priority),
        dailyCapacity: Number(capacity),
      };
      return warehouse
        ? admin.updateWarehouse(warehouse.id, { version: warehouse.version, ...details })
        : admin.createWarehouse({ code: code.trim().toUpperCase(), ...details });
    },
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['admin', 'warehouses'] });
      toast.success(warehouse ? 'Warehouse saved.' : 'Warehouse created.');
      onDone();
    },
  });
  const problem = save.error instanceof ApiError ? save.error : null;
  const set = (field: keyof WarehouseAddress) => (event: React.ChangeEvent<HTMLInputElement>) =>
    setAddress((current) => ({ ...current, [field]: event.target.value }));
  const submit = (event: FormEvent) => {
    event.preventDefault();
    save.mutate();
  };

  return (
    <Card className="h-fit">
      <CardHeader title={warehouse ? `Edit ${warehouse.code}` : 'New warehouse'} />
      <form onSubmit={submit} className="space-y-3 px-5 py-5" noValidate>
        {problem?.code === 'VERSION_CONFLICT' ? (
          <Alert tone="warning" title="Someone else changed this warehouse">Close the form and open it again to see their changes.</Alert>
        ) : problem && problem.fieldErrors.length === 0 ? (
          <FormError error={problem} />
        ) : null}
        {!warehouse && (
          <Field label="Code" hint="Like EAST-1. It cannot be changed later." error={problem?.fieldError('code')}>
            {(props) => <Input {...props} className="font-mono uppercase" maxLength={20} value={code} onChange={(e) => setCode(e.target.value)} />}
          </Field>
        )}
        <Field label="Name" error={problem?.fieldError('name')}>
          {(props) => <Input {...props} maxLength={100} value={name} onChange={(e) => setName(e.target.value)} />}
        </Field>
        <Field label="Address" error={problem?.fieldError('address.line1')}>
          {(props) => <Input {...props} maxLength={200} value={address.line1} onChange={set('line1')} />}
        </Field>
        <div className="grid grid-cols-2 gap-3">
          <Field label="City" error={problem?.fieldError('address.city')}>
            {(props) => <Input {...props} maxLength={100} value={address.city} onChange={set('city')} />}
          </Field>
          <Field label="Postal code" error={problem?.fieldError('address.postalCode')}>
            {(props) => <Input {...props} maxLength={20} value={address.postalCode} onChange={set('postalCode')} />}
          </Field>
          <Field label="Region">
            {(props) => <Input {...props} maxLength={100} value={address.region ?? ''} onChange={set('region')} />}
          </Field>
          <Field label="Country" error={problem?.fieldError('address.countryCode')}>
            {(props) => <Input {...props} className="uppercase" maxLength={2} value={address.countryCode} onChange={set('countryCode')} />}
          </Field>
          <Field label="Priority" hint="Lower is preferred." error={problem?.fieldError('priority')}>
            {(props) => <Input {...props} inputMode="numeric" value={priority} onChange={(e) => setPriority(e.target.value)} />}
          </Field>
          <Field label="Orders per day" error={problem?.fieldError('dailyCapacity')}>
            {(props) => <Input {...props} inputMode="numeric" value={capacity} onChange={(e) => setCapacity(e.target.value)} />}
          </Field>
        </div>
        <Checkbox label="Active: receives new orders" checked={active} onChange={(e) => setActive(e.target.checked)} />
        <div className="flex justify-end gap-2 pt-2">
          <Button variant="ghost" onClick={onDone}>
            Cancel
          </Button>
          <Button type="submit" variant="primary" loading={save.isPending} disabled={!name.trim() || (!warehouse && !code.trim())}>
            {warehouse ? 'Save' : 'Create'}
          </Button>
        </div>
      </form>
    </Card>
  );
}
