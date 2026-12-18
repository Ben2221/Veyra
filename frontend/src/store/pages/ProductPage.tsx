import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useLocation, useNavigate, useParams } from 'react-router';
import { ApiError } from '../../lib/api/client';
import { catalog } from '../../lib/api/endpoints';
import type { ProductDetail } from '../../lib/api/types';
import { useAuth } from '../../lib/auth';
import { formatMoney } from '../../lib/format';
import { useDocumentTitle } from '../../lib/use-document-title';
import { CheckIcon } from '../../components/icons';
import { ProductImage } from '../../components/product-image';
import { StockBadge } from '../../components/status';
import { useToast } from '../../components/toast';
import { Button, ButtonLink, ErrorState, FormError, Skeleton, cx } from '../../components/ui';
import { useCartMutations } from '../cart';
import { QuantityStepper } from '../QuantityStepper';

export function ProductPage() {
  const { id = '' } = useParams();
  const product = useQuery({ queryKey: ['product', id], queryFn: () => catalog.product(id) });
  useDocumentTitle(product.data?.name);

  if (product.isPending) {
    return (
      <div role="status" aria-label="Loading product" className="mx-auto grid max-w-7xl gap-10 px-4 py-10 sm:px-6 md:grid-cols-2">
        <Skeleton className="aspect-square rounded-2xl" />
        <div className="space-y-4">
          <Skeleton className="h-8 w-2/3" />
          <Skeleton className="h-6 w-1/4" />
          <Skeleton className="h-24 w-full" />
        </div>
      </div>
    );
  }
  if (product.isError) {
    const missing = product.error instanceof ApiError && product.error.status === 404;
    return (
      <div className="mx-auto max-w-7xl px-4 py-10 sm:px-6">
        <ErrorState
          title={missing ? 'This product is no longer available' : undefined}
          error={product.error}
          onRetry={missing ? undefined : () => product.refetch()}
        />
        {missing && (
          <div className="text-center">
            <ButtonLink to="/products">Browse products</ButtonLink>
          </div>
        )}
      </div>
    );
  }
  return <ProductView product={product.data} />;
}

function ProductView({ product }: { product: ProductDetail }) {
  const { session } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const toast = useToast();
  const { add } = useCartMutations();
  const firstAvailable = product.variants.find((variant) => variant.stock !== 'OUT_OF_STOCK') ?? product.variants[0];
  const [sku, setSku] = useState(firstAvailable?.sku ?? '');
  const [quantity, setQuantity] = useState(1);
  const [imageIndex, setImageIndex] = useState(0);
  const [added, setAdded] = useState(false);
  const variant = product.variants.find((item) => item.sku === sku) ?? firstAvailable;
  const image = product.images[imageIndex] ?? product.images[0];
  const purchasable = product.status === 'ACTIVE' && variant !== undefined && variant.stock !== 'OUT_OF_STOCK';

  const addToCart = () => {
    if (!variant) return;
    if (session.status !== 'signed-in') {
      navigate(`/sign-in?next=${encodeURIComponent(location.pathname)}`);
      return;
    }
    add.mutate(
      { sku: variant.sku, quantity },
      {
        onSuccess: () => {
          setAdded(true);
          toast.success(`${product.name} added to your cart.`);
        },
      },
    );
  };

  return (
    <div className="mx-auto max-w-7xl px-4 py-10 sm:px-6">
      <nav aria-label="Breadcrumb" className="mb-6 text-[13px] text-ink-muted">
        <Link to="/products" className="hover:text-ink">
          Shop
        </Link>
        <span className="mx-1.5 text-ink-faint">/</span>
        <Link to={`/products?category=${product.category.slug}`} className="hover:text-ink">
          {product.category.name}
        </Link>
        <span className="mx-1.5 text-ink-faint">/</span>
        <span className="text-ink">{product.name}</span>
      </nav>

      <div className="grid gap-10 md:grid-cols-2 lg:gap-16">
        <div>
          <ProductImage
            src={image?.url}
            alt={image?.altText ?? product.name}
            name={product.name}
            className="aspect-square rounded-2xl border border-line"
          />
          {product.images.length > 1 && (
            <div className="mt-3 flex gap-3">
              {product.images.map((item, index) => (
                <button
                  key={item.url}
                  type="button"
                  onClick={() => setImageIndex(index)}
                  aria-label={`Show picture ${index + 1}`}
                  aria-pressed={index === imageIndex}
                  className={cx('rounded-lg border-2', index === imageIndex ? 'border-accent' : 'border-transparent')}
                >
                  <ProductImage src={item.url} alt="" name={product.name} className="size-16 rounded-md" />
                </button>
              ))}
            </div>
          )}
        </div>

        <div className="md:pt-4">
          <p className="text-[13px] font-medium tracking-wide text-accent uppercase">{product.category.name}</p>
          <h1 className="mt-2 text-3xl font-semibold tracking-tight text-ink">{product.name}</h1>
          <p className="mt-3 text-2xl text-ink tabular">{variant ? formatMoney(variant.price) : '—'}</p>
          <p className="mt-6 max-w-prose text-[15px] leading-7 text-ink-muted">{product.description}</p>

          {product.variants.length > 1 && (
            <fieldset className="mt-8">
              <legend className="text-[13px] font-medium text-ink">Option</legend>
              <div className="mt-2.5 flex flex-wrap gap-2">
                {product.variants.map((item) => {
                  const selected = item.sku === variant?.sku;
                  const soldOut = item.stock === 'OUT_OF_STOCK';
                  return (
                    <label
                      key={item.sku}
                      className={cx(
                        'relative cursor-pointer rounded-lg border px-4 py-2 text-sm transition-colors has-[:focus-visible]:ring-2 has-[:focus-visible]:ring-accent/30',
                        selected ? 'border-accent bg-accent-soft font-medium text-ink' : 'border-line-strong text-ink hover:border-ink-faint',
                        soldOut && 'text-ink-faint line-through decoration-ink-faint',
                      )}
                    >
                      <input
                        type="radio"
                        name="variant"
                        value={item.sku}
                        checked={selected}
                        onChange={() => {
                          setSku(item.sku);
                          setAdded(false);
                        }}
                        className="sr-only"
                      />
                      {item.name}
                      {item.price.amountMinor !== product.variants[0]?.price.amountMinor && (
                        <span className="ml-1.5 text-ink-muted tabular">{formatMoney(item.price)}</span>
                      )}
                    </label>
                  );
                })}
              </div>
            </fieldset>
          )}

          <div className="mt-6 flex items-center gap-3">
            <StockBadge stock={variant?.stock} />
            {variant && <span className="font-mono text-xs text-ink-faint">SKU {variant.sku}</span>}
          </div>

          {product.status !== 'ACTIVE' ? (
            <p className="mt-8 text-sm text-ink-muted">This product is not on sale at the moment.</p>
          ) : (
            <div className="mt-8 flex flex-wrap items-center gap-3">
              <QuantityStepper value={quantity} onChange={setQuantity} disabled={!purchasable} label={`Quantity of ${product.name}`} />
              <Button variant="primary" size="lg" className="min-w-48 flex-1 sm:flex-none" onClick={addToCart} loading={add.isPending} disabled={!purchasable}>
                {purchasable ? 'Add to cart' : 'Out of stock'}
              </Button>
            </div>
          )}
          {add.isError && (
            <div className="mt-4">
              <FormError error={add.error} />
            </div>
          )}
          {added && !add.isPending && (
            <p className="mt-4 flex items-center gap-2 text-sm text-positive" role="status">
              <CheckIcon /> Added.{' '}
              <Link to="/cart" className="font-medium text-ink underline underline-offset-4">
                View cart
              </Link>
            </p>
          )}

          <div className="mt-10 border-t border-line pt-6 text-sm text-ink-muted">
            <p>Stock is reserved for you when you place the order, not when you add to the cart.</p>
          </div>
        </div>
      </div>
    </div>
  );
}
