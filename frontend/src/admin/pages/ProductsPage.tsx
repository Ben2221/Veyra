import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { Link } from 'react-router';
import { admin } from '../../lib/api/endpoints';
import type { ProductStatus } from '../../lib/api/types';
import { formatMoney, humanize } from '../../lib/format';
import { useDocumentTitle } from '../../lib/use-document-title';
import { PlusIcon, SearchIcon, TagIcon } from '../../components/icons';
import { ProductImage } from '../../components/product-image';
import {
  Badge,
  ButtonLink,
  Card,
  EmptyState,
  ErrorState,
  Input,
  LoadingBlock,
  PageHeader,
  Pagination,
  Select,
  Table,
  Td,
  Th,
  cx,
  type Tone,
} from '../../components/ui';
import { useCategories } from '../../store/catalog';
import { FilterBar, useListParams } from '../shared';

const statusTone: Record<ProductStatus, Tone> = { DRAFT: 'neutral', ACTIVE: 'positive', ARCHIVED: 'warning' };

export function ProductStatusBadge({ status }: { status: ProductStatus }) {
  return <Badge tone={statusTone[status]}>{humanize(status)}</Badge>;
}

export function ProductsPage() {
  useDocumentTitle('Products');
  const { values, page, set } = useListParams(['q', 'category', 'status'] as const);
  const categories = useCategories();
  const [text, setText] = useState(values.q);

  // Searches after a pause in typing, rather than on every key.
  useEffect(() => {
    const timer = window.setTimeout(() => {
      if (text.trim() !== values.q) set({ q: text.trim() });
    }, 300);
    return () => window.clearTimeout(timer);
  }, [text]); // eslint-disable-line react-hooks/exhaustive-deps

  const query = { q: values.q || undefined, category: values.category || undefined, status: values.status as ProductStatus | '', page };
  const products = useQuery({
    queryKey: ['admin', 'products', query],
    queryFn: () => admin.products(query),
    placeholderData: keepPreviousData,
  });

  return (
    <>
      <PageHeader
        title="Products"
        description="Everything in the catalogue, including drafts and archived products."
        actions={
          <ButtonLink to="/admin/products/new" variant="primary">
            <PlusIcon /> New product
          </ButtonLink>
        }
      />
      <Card>
        <FilterBar>
          <div className="relative w-full max-w-xs">
            <SearchIcon className="pointer-events-none absolute top-1/2 left-3 -translate-y-1/2 text-ink-faint" />
            <Input value={text} onChange={(event) => setText(event.target.value)} placeholder="Search by name" aria-label="Search products" className="pl-9" />
          </div>
          <Select value={values.category} onChange={(event) => set({ category: event.target.value })} aria-label="Category" className="w-44">
            <option value="">All categories</option>
            {categories.data?.map((category) => (
              <option key={category.id} value={category.slug}>
                {category.name}
              </option>
            ))}
          </Select>
          <Select value={values.status} onChange={(event) => set({ status: event.target.value })} aria-label="Status" className="w-36">
            <option value="">Any status</option>
            <option value="ACTIVE">Active</option>
            <option value="DRAFT">Draft</option>
            <option value="ARCHIVED">Archived</option>
          </Select>
        </FilterBar>
        {products.isPending ? (
          <LoadingBlock rows={8} />
        ) : products.isError ? (
          <ErrorState error={products.error} onRetry={() => products.refetch()} />
        ) : products.data.items.length === 0 ? (
          <EmptyState icon={<TagIcon />} title="No products match" description="Change the filters, or create a product." />
        ) : (
          <div className={cx(products.isPlaceholderData && 'opacity-60')}>
            <Table label="Products">
              <thead>
                <tr>
                  <Th>Product</Th>
                  <Th>Category</Th>
                  <Th>Status</Th>
                  <Th>Stock</Th>
                  <Th align="right">From</Th>
                </tr>
              </thead>
              <tbody>
                {products.data.items.map((product) => (
                  <tr key={product.id} className="hover:bg-subtle/50">
                    <Td>
                      <Link to={`/admin/products/${product.id}`} className="flex items-center gap-3">
                        <ProductImage src={product.imageUrl} alt="" name={product.name} className="size-10 shrink-0 rounded-md border border-line" />
                        <span className="font-medium text-ink hover:underline">{product.name}</span>
                      </Link>
                    </Td>
                    <Td className="text-ink-muted">
                      {categories.data?.find((category) => category.slug === product.categorySlug)?.name ?? product.categorySlug}
                    </Td>
                    <Td><ProductStatusBadge status={product.status} /></Td>
                    <Td className={product.inStock ? 'text-ink-muted' : 'text-negative'}>{product.inStock ? 'In stock' : 'Out of stock'}</Td>
                    <Td align="right">{formatMoney(product.fromPrice)}</Td>
                  </tr>
                ))}
              </tbody>
            </Table>
            <Pagination page={products.data.page} totalPages={products.data.totalPages} totalItems={products.data.totalItems} noun="products" onChange={(next) => set({ page: String(next) })} />
          </div>
        )}
      </Card>
    </>
  );
}
