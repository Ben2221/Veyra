import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type ChangeEvent, type FormEvent } from 'react';
import { Link, Navigate, useNavigate } from 'react-router';
import { ApiError, idempotencyKey } from '../../lib/api/client';
import { account as accountApi, orders } from '../../lib/api/endpoints';
import type { ShippingAddress } from '../../lib/api/types';
import { formatMoney } from '../../lib/format';
import { useDocumentTitle } from '../../lib/use-document-title';
import { ProductImage } from '../../components/product-image';
import { Alert, Button, ErrorState, Field, FormError, Input, LoadingBlock, Select } from '../../components/ui';
import { cartKey, useCart } from '../cart';

export const COUNTRIES: [string, string][] = [
  ['US', 'United States'],
  ['CA', 'Canada'],
  ['GB', 'United Kingdom'],
  ['IE', 'Ireland'],
  ['DE', 'Germany'],
  ['FR', 'France'],
  ['NL', 'Netherlands'],
  ['ES', 'Spain'],
  ['IT', 'Italy'],
  ['SE', 'Sweden'],
  ['AU', 'Australia'],
  ['NZ', 'New Zealand'],
  ['IN', 'India'],
  ['JP', 'Japan'],
  ['SG', 'Singapore'],
];

const emptyAddress: ShippingAddress = {
  recipient: '',
  line1: '',
  line2: '',
  city: '',
  region: '',
  postalCode: '',
  countryCode: 'US',
};

export function CheckoutPage() {
  useDocumentTitle('Checkout');
  const cart = useCart();
  const account = useQuery({ queryKey: ['account'], queryFn: accountApi.get });

  if (cart.isPending || account.isPending) {
    return <div className="mx-auto max-w-5xl px-4 py-10 sm:px-6"><LoadingBlock label="Preparing checkout" rows={6} /></div>;
  }
  if (cart.isError) return <div className="mx-auto max-w-5xl px-4 py-10"><ErrorState error={cart.error} onRetry={() => cart.refetch()} /></div>;
  if (cart.data.items.length === 0) return <Navigate to="/cart" replace />;
  return <CheckoutForm email={account.data?.email ?? ''} name={account.data?.fullName ?? ''} />;
}

function CheckoutForm({ email, name }: { email: string; name: string }) {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const cart = useCart();
  const [contactEmail, setContactEmail] = useState(email);
  const [address, setAddress] = useState<ShippingAddress>({ ...emptyAddress, recipient: name });
  // One key for this checkout. A repeated click, or a retry after a lost answer, then returns the
  // order that was already placed instead of placing a second one.
  const [key] = useState(idempotencyKey);

  const place = useMutation({
    mutationFn: () => {
      const data = cart.data!;
      return orders.place(key, {
        expectedTotal: data.subtotal,
        contactEmail: contactEmail.trim(),
        shippingAddress: {
          ...address,
          recipient: address.recipient.trim(),
          line1: address.line1.trim(),
          line2: address.line2?.trim() || null,
          city: address.city.trim(),
          region: address.region?.trim() || null,
          postalCode: address.postalCode.trim(),
        },
      });
    },
    onSuccess: (order) => {
      queryClient.invalidateQueries({ queryKey: ['orders'] });
      navigate(`/orders/${order.id}/payment`, { replace: true });
    },
    onError: (error) => {
      // The cart is shown again with today's prices, so the customer can confirm the new total.
      if (error instanceof ApiError && ['PRICE_CHANGED', 'PRODUCT_UNAVAILABLE', 'CART_EMPTY'].includes(error.code)) {
        void queryClient.invalidateQueries({ queryKey: cartKey });
      }
    },
  });

  const problem = place.error instanceof ApiError ? place.error : null;
  const fieldError = (field: string) => problem?.fieldError(`shippingAddress.${field}`);
  const set = (field: keyof ShippingAddress) => (event: ChangeEvent<HTMLInputElement | HTMLSelectElement>) =>
    setAddress((current) => ({ ...current, [field]: event.target.value }));

  const submit = (event: FormEvent) => {
    event.preventDefault();
    place.mutate();
  };

  const data = cart.data!;
  const unavailable = data.items.some((item) => !item.available);
  const complete =
    contactEmail.trim() && address.recipient.trim() && address.line1.trim() && address.city.trim() && address.postalCode.trim();

  return (
    <div className="mx-auto max-w-5xl px-4 py-10 sm:px-6">
      <nav aria-label="Breadcrumb" className="mb-2 text-[13px] text-ink-muted">
        <Link to="/cart" className="hover:text-ink">
          Cart
        </Link>
        <span className="mx-1.5 text-ink-faint">/</span>
        <span className="text-ink">Checkout</span>
      </nav>
      <h1 className="text-3xl font-semibold tracking-tight text-ink">Checkout</h1>

      <form onSubmit={submit} className="mt-8 grid gap-10 lg:grid-cols-[1fr_340px]" noValidate>
        <div className="space-y-8">
          {problem && (
            <FormError
              error={
                problem.code === 'PRICE_CHANGED'
                  ? new ApiError({ ...problem, detail: 'Prices changed while you were checking out. Review the new total and place the order again.' })
                  : problem
              }
            />
          )}
          <fieldset className="space-y-4">
            <legend className="mb-4 text-[15px] font-semibold text-ink">Contact</legend>
            <Field label="Email for order updates" error={problem?.fieldError('contactEmail')}>
              {(props) => (
                <Input {...props} type="email" autoComplete="email" required value={contactEmail} onChange={(e) => setContactEmail(e.target.value)} />
              )}
            </Field>
          </fieldset>

          <fieldset className="space-y-4">
            <legend className="mb-4 text-[15px] font-semibold text-ink">Shipping address</legend>
            <Field label="Full name" error={fieldError('recipient')}>
              {(props) => <Input {...props} autoComplete="shipping name" required maxLength={200} value={address.recipient} onChange={set('recipient')} />}
            </Field>
            <Field label="Address" error={fieldError('line1')}>
              {(props) => (
                <Input {...props} autoComplete="shipping address-line1" required maxLength={200} value={address.line1} onChange={set('line1')} />
              )}
            </Field>
            <Field label="Apartment, suite (optional)" error={fieldError('line2')}>
              {(props) => (
                <Input {...props} autoComplete="shipping address-line2" maxLength={200} value={address.line2 ?? ''} onChange={set('line2')} />
              )}
            </Field>
            <div className="grid gap-4 sm:grid-cols-2">
              <Field label="City" error={fieldError('city')}>
                {(props) => <Input {...props} autoComplete="shipping address-level2" required maxLength={100} value={address.city} onChange={set('city')} />}
              </Field>
              <Field label="State or region (optional)" error={fieldError('region')}>
                {(props) => (
                  <Input {...props} autoComplete="shipping address-level1" maxLength={100} value={address.region ?? ''} onChange={set('region')} />
                )}
              </Field>
              <Field label="Postal code" error={fieldError('postalCode')}>
                {(props) => (
                  <Input {...props} autoComplete="shipping postal-code" required maxLength={20} value={address.postalCode} onChange={set('postalCode')} />
                )}
              </Field>
              <Field label="Country" error={fieldError('countryCode')}>
                {(props) => (
                  <Select {...props} autoComplete="shipping country" value={address.countryCode} onChange={set('countryCode')}>
                    {COUNTRIES.map(([code, label]) => (
                      <option key={code} value={code}>
                        {label}
                      </option>
                    ))}
                  </Select>
                )}
              </Field>
            </div>
          </fieldset>
        </div>

        <aside aria-label="Order summary" className="h-fit rounded-xl border border-line bg-surface p-5 lg:sticky lg:top-24">
          <h2 className="text-[15px] font-semibold text-ink">Your order</h2>
          <ul className="mt-4 space-y-3">
            {data.items.map((item) => (
              <li key={item.sku} className="flex items-center gap-3 text-sm">
                <ProductImage src={item.imageUrl} alt="" name={item.productName} className="size-12 shrink-0 rounded-md border border-line" />
                <div className="min-w-0 flex-1">
                  <p className="truncate text-ink">{item.productName}</p>
                  <p className="text-[13px] text-ink-muted">
                    {item.variantName} · {item.quantity} ×
                  </p>
                </div>
                <p className="text-ink tabular">{formatMoney(item.lineTotal)}</p>
              </li>
            ))}
          </ul>
          <dl className="mt-5 space-y-2 border-t border-line pt-4 text-sm">
            <div className="flex justify-between">
              <dt className="text-ink-muted">Shipping</dt>
              <dd>Free</dd>
            </div>
            <div className="flex justify-between text-base font-semibold">
              <dt>Total</dt>
              <dd className="tabular">{formatMoney(data.subtotal)}</dd>
            </div>
          </dl>
          {unavailable && (
            <div className="mt-4">
              <Alert tone="warning">Remove unavailable items from your cart first.</Alert>
            </div>
          )}
          <Button type="submit" variant="primary" size="lg" className="mt-5 w-full" loading={place.isPending} disabled={!complete || unavailable}>
            Place order
          </Button>
          <p className="mt-3 text-center text-[13px] text-ink-muted">You pay on the next step.</p>
        </aside>
      </form>
    </div>
  );
}
