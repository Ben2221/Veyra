import { Link } from 'react-router';
import type { CartItem } from '../../lib/api/types';
import { formatMoney } from '../../lib/format';
import { useDocumentTitle } from '../../lib/use-document-title';
import { BagIcon, TrashIcon } from '../../components/icons';
import { ProductImage } from '../../components/product-image';
import { Alert, ButtonLink, EmptyState, ErrorState, FormError, LoadingBlock, cx } from '../../components/ui';
import { cartCount, useCart, useCartMutations } from '../cart';
import { QuantityStepper } from '../QuantityStepper';

export function CartPage() {
  useDocumentTitle('Cart');
  const cart = useCart();
  const { setQuantity, remove } = useCartMutations();

  if (cart.isPending) return <div className="mx-auto max-w-5xl px-4 py-10 sm:px-6"><LoadingBlock label="Loading your cart" /></div>;
  if (cart.isError) {
    return (
      <div className="mx-auto max-w-5xl px-4 py-10 sm:px-6">
        <ErrorState error={cart.error} onRetry={() => cart.refetch()} />
      </div>
    );
  }

  const items = cart.data.items;
  const unavailable = items.filter((item) => !item.available);
  const changed = items.filter((item) => item.priceChanged);
  const busySku = setQuantity.isPending ? setQuantity.variables?.sku : remove.isPending ? remove.variables : undefined;

  return (
    <div className="mx-auto max-w-5xl px-4 py-10 sm:px-6">
      <h1 className="text-3xl font-semibold tracking-tight text-ink">Cart</h1>
      {items.length === 0 ? (
        <div className="mt-8 rounded-xl border border-line bg-surface">
          <EmptyState
            icon={<BagIcon />}
            title="Your cart is empty"
            description="Products you add will wait here until you check out."
            action={<ButtonLink to="/products" variant="primary">Browse products</ButtonLink>}
          />
        </div>
      ) : (
        <div className="mt-8 grid gap-10 lg:grid-cols-[1fr_320px]">
          <section aria-label="Items">
            <div className="space-y-3">
              {unavailable.length > 0 && (
                <Alert tone="warning" title="Some items can no longer be ordered">
                  Remove them to check out: {unavailable.map((item) => item.productName).join(', ')}.
                </Alert>
              )}
              {changed.length > 0 && (
                <Alert tone="info" title="Prices have changed since you added some items">
                  The cart shows today’s prices, which are the prices you will pay.
                </Alert>
              )}
              {(setQuantity.isError || remove.isError) && <FormError error={setQuantity.error ?? remove.error} />}
            </div>
            <ul className="mt-3 divide-y divide-line border-y border-line">
              {items.map((item) => (
                <CartLine
                  key={item.sku}
                  item={item}
                  busy={busySku === item.sku}
                  onQuantity={(quantity) => setQuantity.mutate({ sku: item.sku, quantity })}
                  onRemove={() => remove.mutate(item.sku)}
                />
              ))}
            </ul>
          </section>

          <aside aria-label="Order summary" className="h-fit rounded-xl border border-line bg-surface p-5 lg:sticky lg:top-24">
            <h2 className="text-[15px] font-semibold text-ink">Summary</h2>
            <dl className="mt-4 space-y-2.5 text-sm">
              <div className="flex justify-between">
                <dt className="text-ink-muted">Items</dt>
                <dd className="tabular">{cartCount(cart.data)}</dd>
              </div>
              <div className="flex justify-between">
                <dt className="text-ink-muted">Shipping</dt>
                <dd>Free</dd>
              </div>
              <div className="flex justify-between border-t border-line pt-3 text-base font-semibold">
                <dt>Total</dt>
                <dd className="tabular">{formatMoney(cart.data.subtotal)}</dd>
              </div>
            </dl>
            <ButtonLink
              to="/checkout"
              variant="primary"
              size="lg"
              className={cx('mt-5 w-full', unavailable.length > 0 && 'pointer-events-none opacity-50')}
              aria-disabled={unavailable.length > 0}
            >
              Check out
            </ButtonLink>
            <Link to="/products" className="mt-3 block text-center text-sm text-ink-muted hover:text-ink">
              Continue shopping
            </Link>
          </aside>
        </div>
      )}
    </div>
  );
}

function CartLine({
  item,
  busy,
  onQuantity,
  onRemove,
}: {
  item: CartItem;
  busy: boolean;
  onQuantity: (quantity: number) => void;
  onRemove: () => void;
}) {
  return (
    <li className={cx('flex gap-4 py-5 transition-opacity', busy && 'opacity-60')}>
      <Link to={`/products/${item.productId}`} className="shrink-0">
        <ProductImage src={item.imageUrl} alt={item.productName} name={item.productName} className="size-24 rounded-lg border border-line" />
      </Link>
      <div className="flex min-w-0 flex-1 flex-col">
        <div className="flex justify-between gap-4">
          <div className="min-w-0">
            <Link to={`/products/${item.productId}`} className="font-medium text-ink hover:underline hover:underline-offset-4">
              {item.productName}
            </Link>
            <p className="text-[13px] text-ink-muted">{item.variantName}</p>
          </div>
          <p className="text-sm font-medium text-ink tabular">{formatMoney(item.lineTotal)}</p>
        </div>
        <p className="mt-1 text-[13px] text-ink-muted tabular">
          {formatMoney(item.unitPrice)} each
          {item.priceChanged && <span className="ml-2 text-info">was {formatMoney(item.priceWhenAdded)}</span>}
        </p>
        {!item.available && <p className="mt-1 text-[13px] text-negative">No longer available</p>}
        {item.available && item.stock === 'OUT_OF_STOCK' && (
          <p className="mt-1 text-[13px] text-warning">Out of stock at the moment</p>
        )}
        <div className="mt-auto flex items-center justify-between pt-3">
          <QuantityStepper size="sm" value={item.quantity} onChange={onQuantity} disabled={busy || !item.available} label={`Quantity of ${item.productName}`} />
          <button
            type="button"
            onClick={onRemove}
            disabled={busy}
            className="inline-flex items-center gap-1.5 text-[13px] text-ink-muted hover:text-negative disabled:opacity-50"
          >
            <TrashIcon /> Remove
          </button>
        </div>
      </div>
    </li>
  );
}
