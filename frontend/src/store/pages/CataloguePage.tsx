import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { Link, useSearchParams } from 'react-router';
import { catalog } from '../../lib/api/endpoints';
import { parseMinor } from '../../lib/format';
import { useDocumentTitle } from '../../lib/use-document-title';
import { SearchIcon, XIcon } from '../../components/icons';
import { Button, EmptyState, ErrorState, Input, Pagination, Select, cx } from '../../components/ui';
import { ProductCard, ProductGridSkeleton, useCategories } from '../catalog';

const PAGE_SIZE = 12;

const sortOptions = [
  // Without a sort, the catalogue shows the newest first and a search the best matches first.
  { value: '', label: '' },
  { value: 'createdAt,desc', label: 'Newest' },
  { value: 'price,asc', label: 'Price, low to high' },
  { value: 'price,desc', label: 'Price, high to low' },
  { value: 'name,asc', label: 'Name, A to Z' },
];

/**
 * The catalogue and the search results: one page, because both filter and sort the same way.
 * Every filter lives in the URL, so a result can be bookmarked, shared and reached with Back.
 */
export function CataloguePage({ mode }: { mode: 'browse' | 'search' }) {
  const [params, setParams] = useSearchParams();
  const categories = useCategories();
  const q = mode === 'search' ? (params.get('q') ?? '').trim() : '';
  const category = params.get('category') ?? '';
  const sort = params.get('sort') ?? '';
  const minPrice = params.get('min') ?? '';
  const maxPrice = params.get('max') ?? '';
  const page = Math.max(0, Number(params.get('page') ?? '0') || 0);

  const query = {
    q: q || undefined,
    category: category || undefined,
    sort: sort || undefined,
    minPrice: parseMinor(minPrice) ?? undefined,
    maxPrice: parseMinor(maxPrice) ?? undefined,
    page,
    size: PAGE_SIZE,
  };
  const enabled = mode === 'browse' || q.length > 0;
  const products = useQuery({
    queryKey: ['products', query],
    queryFn: () => catalog.products(query),
    placeholderData: keepPreviousData,
    enabled,
  });

  const categoryName = (slug: string) => categories.data?.find((c) => c.slug === slug)?.name;
  const title = mode === 'search' ? (q ? `Results for “${q}”` : 'Search') : category ? (categoryName(category) ?? 'Products') : 'All products';
  useDocumentTitle(title);

  const update = (changes: Record<string, string | null>) => {
    const next = new URLSearchParams(params);
    for (const [key, value] of Object.entries(changes)) {
      if (value) next.set(key, value);
      else next.delete(key);
    }
    if (!('page' in changes)) next.delete('page');
    setParams(next);
  };

  const filtersActive = Boolean(category || minPrice || maxPrice);

  return (
    <div className="mx-auto max-w-7xl px-4 py-10 sm:px-6">
      <div className="mb-8 flex flex-wrap items-end justify-between gap-4 border-b border-line pb-6">
        <div>
          <nav aria-label="Breadcrumb" className="mb-2 text-[13px] text-ink-muted">
            <Link to="/" className="hover:text-ink">
              Home
            </Link>
            <span className="mx-1.5 text-ink-faint">/</span>
            <span>{mode === 'search' ? 'Search' : 'Shop'}</span>
          </nav>
          <h1 className="text-3xl font-semibold tracking-tight text-ink">{title}</h1>
          {products.data && enabled && (
            <p className="mt-1 text-sm text-ink-muted tabular" aria-live="polite">
              {products.data.totalItems} {products.data.totalItems === 1 ? 'product' : 'products'}
            </p>
          )}
        </div>
        <label className="flex items-center gap-2 text-sm text-ink-muted">
          Sort by
          <Select value={sort} onChange={(event) => update({ sort: event.target.value })} className="w-48">
            {sortOptions
              .filter((option) => mode === 'search' || option.value !== 'createdAt,desc')
              .map((option) => (
                <option key={option.value} value={option.value}>
                  {option.value === '' ? (mode === 'search' ? 'Best match' : 'Newest') : option.label}
                </option>
              ))}
          </Select>
        </label>
      </div>

      <div className="grid gap-10 lg:grid-cols-[220px_1fr]">
        <aside aria-label="Filters" className="space-y-8">
          <div>
            <h2 className="text-[13px] font-semibold tracking-wide text-ink uppercase">Category</h2>
            <ul className="mt-3 space-y-0.5">
              {[{ slug: '', name: 'All categories' }, ...(categories.data ?? [])].map((item) => (
                <li key={item.slug || 'all'}>
                  <button
                    type="button"
                    onClick={() => update({ category: item.slug || null })}
                    aria-pressed={category === item.slug}
                    className={cx(
                      'w-full rounded-md px-2.5 py-1.5 text-left text-sm transition-colors',
                      category === item.slug ? 'bg-subtle font-medium text-ink' : 'text-ink-muted hover:bg-subtle hover:text-ink',
                    )}
                  >
                    {item.name}
                  </button>
                </li>
              ))}
            </ul>
          </div>
          <PriceFilter
            key={`${minPrice}-${maxPrice}`}
            min={minPrice}
            max={maxPrice}
            onApply={(min, max) => update({ min, max })}
          />
          {filtersActive && (
            <Button variant="ghost" size="sm" onClick={() => update({ category: null, min: null, max: null })}>
              <XIcon /> Clear filters
            </Button>
          )}
        </aside>

        <section aria-label="Products">
          {!enabled ? (
            <EmptyState icon={<SearchIcon />} title="Search the catalogue" description="Type a product name or material in the search box." />
          ) : products.isPending ? (
            <ProductGridSkeleton count={PAGE_SIZE} />
          ) : products.isError ? (
            <ErrorState error={products.error} onRetry={() => products.refetch()} />
          ) : products.data.items.length === 0 ? (
            <EmptyState
              icon={<SearchIcon />}
              title={mode === 'search' ? 'No products match your search' : 'No products match these filters'}
              description={mode === 'search' ? 'Try fewer or different words.' : 'Widen the price range or choose another category.'}
              action={
                filtersActive ? (
                  <Button size="sm" onClick={() => update({ category: null, min: null, max: null })}>
                    Clear filters
                  </Button>
                ) : (
                  <Link to="/products" className="text-sm text-accent hover:underline">
                    Browse all products
                  </Link>
                )
              }
            />
          ) : (
            <div className={cx('transition-opacity', products.isPlaceholderData && 'opacity-60')}>
              <div className="grid grid-cols-2 gap-x-5 gap-y-10 md:grid-cols-3">
                {products.data.items.map((product) => (
                  <ProductCard key={product.id} product={product} categoryName={categoryName(product.categorySlug)} />
                ))}
              </div>
              <div className="mt-10 border-t border-line">
                <Pagination
                  page={products.data.page}
                  totalPages={products.data.totalPages}
                  totalItems={products.data.totalItems}
                  noun="products"
                  onChange={(next) => {
                    update({ page: String(next) });
                    window.scrollTo({ top: 0 });
                  }}
                />
              </div>
            </div>
          )}
        </section>
      </div>
    </div>
  );
}

function PriceFilter({ min, max, onApply }: { min: string; max: string; onApply: (min: string | null, max: string | null) => void }) {
  const [from, setFrom] = useState(min);
  const [to, setTo] = useState(max);
  const fromValue = from ? parseMinor(from) : null;
  const toValue = to ? parseMinor(to) : null;
  const invalid =
    (from !== '' && fromValue === null) ||
    (to !== '' && toValue === null) ||
    (fromValue !== null && toValue !== null && fromValue > toValue);

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (!invalid) onApply(from || null, to || null);
  };

  return (
    <form onSubmit={submit} aria-labelledby="price-heading">
      <h2 id="price-heading" className="text-[13px] font-semibold tracking-wide text-ink uppercase">
        Price (USD)
      </h2>
      <div className="mt-3 flex items-center gap-2">
        <Input inputMode="decimal" placeholder="Min" aria-label="Minimum price" value={from} onChange={(e) => setFrom(e.target.value)} />
        <span className="text-ink-faint">–</span>
        <Input inputMode="decimal" placeholder="Max" aria-label="Maximum price" value={to} onChange={(e) => setTo(e.target.value)} />
      </div>
      {invalid && <p className="mt-2 text-[13px] text-negative">Enter prices like 25 or 25.50, lowest first.</p>}
      <Button type="submit" size="sm" className="mt-3 w-full" disabled={invalid}>
        Apply price
      </Button>
    </form>
  );
}
