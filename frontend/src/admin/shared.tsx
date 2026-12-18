import { useQuery } from '@tanstack/react-query';
import { useSearchParams } from 'react-router';
import { admin } from '../lib/api/endpoints';
import type { Warehouse } from '../lib/api/types';

export function useWarehouses() {
  return useQuery({ queryKey: ['admin', 'warehouses'], queryFn: admin.warehouses, staleTime: 60_000 });
}

export function warehouseLabel(warehouses: Warehouse[] | undefined, id: string): string {
  const warehouse = warehouses?.find((item) => item.id === id);
  return warehouse ? warehouse.code : id.slice(0, 8);
}

/**
 * Filters and the page number kept in the URL, so that Back returns to the same list and a view
 * can be shared with a colleague.
 */
export function useListParams<K extends string>(keys: readonly K[]) {
  const [params, setParams] = useSearchParams();
  const values = Object.fromEntries(keys.map((key) => [key, params.get(key) ?? ''])) as Record<K, string>;
  const page = Math.max(0, Number(params.get('page') ?? '0') || 0);
  const set = (changes: Partial<Record<K | 'page', string>>) => {
    const next = new URLSearchParams(params);
    for (const [key, value] of Object.entries(changes) as [string, string | undefined][]) {
      if (value) next.set(key, value);
      else next.delete(key);
    }
    if (!('page' in changes)) next.delete('page');
    setParams(next, { replace: true });
  };
  return { values, page, set };
}

export function FilterBar({ children }: { children: React.ReactNode }) {
  return <div className="flex flex-wrap items-center gap-3 border-b border-line px-5 py-3">{children}</div>;
}
