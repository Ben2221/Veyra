import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router';
import { catalog } from '../lib/api/endpoints';
import type { ProductSummary } from '../lib/api/types';
import { formatMoney } from '../lib/format';
import { ProductImage } from '../components/product-image';
import { Skeleton } from '../components/ui';

export function useCategories() {
  return useQuery({ queryKey: ['categories'], queryFn: catalog.categories, staleTime: 5 * 60_000 });
}

export function ProductCard({ product, categoryName }: { product: ProductSummary; categoryName?: string }) {
  return (
    <Link to={`/products/${product.id}`} className="group block" aria-label={`${product.name}, from ${formatMoney(product.fromPrice)}`}>
      <ProductImage
        src={product.imageUrl}
        alt={product.name}
        name={product.name}
        className="aspect-[4/5] rounded-xl border border-line transition-[filter] duration-300 group-hover:brightness-[0.97]"
      />
      <div className="mt-3 flex items-start justify-between gap-3">
        <div className="min-w-0">
          <h3 className="truncate text-sm font-medium text-ink group-hover:underline group-hover:underline-offset-4">
            {product.name}
          </h3>
          {categoryName && <p className="mt-0.5 text-[13px] text-ink-muted">{categoryName}</p>}
        </div>
        <p className="shrink-0 text-sm text-ink tabular">{formatMoney(product.fromPrice)}</p>
      </div>
      {!product.inStock && <p className="mt-1 text-[13px] text-negative">Out of stock</p>}
    </Link>
  );
}

export function ProductGridSkeleton({ count = 8 }: { count?: number }) {
  return (
    <div role="status" aria-label="Loading products" className="grid grid-cols-2 gap-x-5 gap-y-10 md:grid-cols-3 lg:grid-cols-4">
      {Array.from({ length: count }, (_, index) => (
        <div key={index}>
          <Skeleton className="aspect-[4/5] rounded-xl" />
          <Skeleton className="mt-3 h-4 w-3/4" />
          <Skeleton className="mt-2 h-3 w-1/3" />
        </div>
      ))}
    </div>
  );
}
