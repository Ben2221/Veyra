import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it } from 'vitest';
import type { Cart, CartItem, ProductSummary } from '../../lib/api/types';
import { anonymous, mockApi, resetSession, session, usd } from '../../test/api';
import { at, renderPage } from '../../test/render';
import { SignInPage } from './AuthPages';
import { CartPage } from './CartPage';
import { CataloguePage } from './CataloguePage';
import { ProductPage } from './ProductPage';

afterEach(resetSession);

const categories = [
  { id: 'c1', name: 'Kitchen', slug: 'kitchen' },
  { id: 'c2', name: 'Workspace', slug: 'workspace' },
];

function product(id: string, name: string, price: number, extra: Partial<ProductSummary> = {}): ProductSummary {
  return { id, name, status: 'ACTIVE', categorySlug: 'kitchen', fromPrice: usd(price), imageUrl: null, inStock: true, ...extra };
}

function page<T>(items: T[]) {
  return { items, page: 0, size: 12, totalItems: items.length, totalPages: 1 };
}

describe('catalogue', () => {
  it('shows products with their prices and keeps filters in the URL', async () => {
    const api = mockApi({
      ...anonymous(),
      'GET /categories': () => [200, categories],
      'GET /products': ({ query }) => [
        200,
        page(query.get('category') === 'workspace' ? [product('p2', 'Task Lamp', 8900, { categorySlug: 'workspace' })] : [product('p1', 'Stoneware Mug', 1800)]),
      ],
    });
    const { router } = renderPage(<CataloguePage mode="browse" />, { path: '/products' });

    expect(await screen.findByRole('link', { name: /Stoneware Mug, from \$18\.00/ })).toBeInTheDocument();
    expect(screen.getByText('1 product')).toBeInTheDocument();

    await userEvent.click(await screen.findByRole('button', { name: 'Workspace' }));
    expect(await screen.findByRole('link', { name: /Task Lamp/ })).toBeInTheDocument();
    expect(router.state.location.search).toBe('?category=workspace');
    expect(api.calls.at(-1)?.query.get('category')).toBe('workspace');
  });

  it('sends prices to the server in minor units', async () => {
    const api = mockApi({ ...anonymous(), 'GET /categories': () => [200, categories], 'GET /products': () => [200, page([])] });
    renderPage(<CataloguePage mode="browse" />, { path: '/products' });

    await userEvent.type(screen.getByRole('textbox', { name: 'Minimum price' }), '20');
    await userEvent.type(screen.getByRole('textbox', { name: 'Maximum price' }), '45.50');
    await userEvent.click(screen.getByRole('button', { name: 'Apply price' }));

    await waitFor(() => expect(api.find('GET', '/products').at(-1)?.query.get('maxPrice')).toBe('4550'));
    expect(api.find('GET', '/products').at(-1)?.query.get('minPrice')).toBe('2000');
  });

  it('refuses a price range that runs backwards', async () => {
    mockApi({ ...anonymous(), 'GET /categories': () => [200, categories], 'GET /products': () => [200, page([])] });
    renderPage(<CataloguePage mode="browse" />, { path: '/products' });
    await userEvent.type(screen.getByRole('textbox', { name: 'Minimum price' }), '50');
    await userEvent.type(screen.getByRole('textbox', { name: 'Maximum price' }), '10');
    expect(screen.getByRole('button', { name: 'Apply price' })).toBeDisabled();
  });

  it('explains when a search finds nothing', async () => {
    const api = mockApi({ ...anonymous(), 'GET /categories': () => [200, categories], 'GET /products/search': () => [200, page([])] });
    renderPage(<CataloguePage mode="search" />, { path: '/search', url: '/search?q=teapot' });
    expect(await screen.findByText('No products match your search')).toBeInTheDocument();
    expect(api.find('GET', '/products/search')[0]?.query.get('q')).toBe('teapot');
  });

  it('shows a retry when the catalogue cannot be loaded', async () => {
    let failures = 1;
    mockApi({
      ...anonymous(),
      'GET /categories': () => [200, categories],
      'GET /products': () => (failures-- > 0 ? [503, { code: 'CATALOG_UNAVAILABLE', detail: 'The catalogue is unavailable.' }] : [200, page([product('p1', 'Stoneware Mug', 1800)])]),
    });
    renderPage(<CataloguePage mode="browse" />, { path: '/products' });
    expect(await screen.findByText('The catalogue is unavailable.')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: /Try again/ }));
    expect(await screen.findByRole('link', { name: /Stoneware Mug/ })).toBeInTheDocument();
  });
});

describe('product page', () => {
  const detail = {
    id: 'p1',
    version: 1,
    name: 'Stoneware Mug',
    description: 'Hand-glazed mug.',
    status: 'ACTIVE',
    category: categories[0],
    images: [],
    variants: [
      { id: 'v1', sku: 'MUG-STONE-BLACK', name: 'Black', price: usd(1800), stock: 'OUT_OF_STOCK' },
      { id: 'v2', sku: 'MUG-STONE-SAND', name: 'Sand', price: usd(1800), stock: 'LOW_STOCK' },
    ],
  };

  it('preselects an option in stock and adds it to the cart', async () => {
    const api = mockApi({
      ...session(),
      'GET /products/:id': () => [200, detail],
      'POST /cart/items': () => [200, { id: 'cart', items: [], subtotal: usd(0) }],
    });
    renderPage(<ProductPage />, { path: '/products/:id', url: '/products/p1' });

    expect(await screen.findByRole('heading', { name: 'Stoneware Mug' })).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: /Sand/ })).toBeChecked();
    expect(screen.getByText('Only a few left')).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Increase quantity' }));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Add to cart' })).toBeEnabled());
    await userEvent.click(screen.getByRole('button', { name: 'Add to cart' }));

    await waitFor(() => expect(api.find('POST', '/cart/items')).toHaveLength(1));
    expect(api.find('POST', '/cart/items')[0]?.body).toEqual({ sku: 'MUG-STONE-SAND', quantity: 2 });
    expect(await screen.findByText('Stoneware Mug added to your cart.')).toBeInTheDocument();
  });

  it('sends visitors to sign in before adding to the cart', async () => {
    const api = mockApi({ ...anonymous(), 'GET /products/:id': () => [200, detail] });
    renderPage(<ProductPage />, { path: '/products/:id', url: '/products/p1', routes: [at('/sign-in', 'Sign-in page')] });
    await userEvent.click(await screen.findByRole('button', { name: 'Add to cart' }));
    expect(await screen.findByText('Sign-in page')).toBeInTheDocument();
    expect(api.find('POST', '/cart/items')).toHaveLength(0);
  });

  it('cannot add a sold-out option', async () => {
    mockApi({ ...session(), 'GET /products/:id': () => [200, detail] });
    renderPage(<ProductPage />, { path: '/products/:id', url: '/products/p1' });
    await userEvent.click(await screen.findByRole('radio', { name: /Black/ }));
    expect(screen.getByRole('button', { name: 'Out of stock' })).toBeDisabled();
  });
});

describe('cart', () => {
  const item = (sku: string, quantity: number, extra: Partial<CartItem> = {}): CartItem => ({
    id: sku,
    sku,
    productId: 'p1',
    productName: sku === 'LAMP-TASK' ? 'Task Lamp' : 'Stoneware Mug',
    variantName: 'Standard',
    imageUrl: null,
    quantity,
    available: true,
    stock: 'IN_STOCK',
    unitPrice: usd(1800),
    priceWhenAdded: usd(1800),
    priceChanged: false,
    lineTotal: usd(1800 * quantity),
    ...extra,
  });
  const cart = (items: CartItem[]): Cart => ({
    id: 'cart',
    items,
    subtotal: usd(items.reduce((sum, entry) => sum + entry.lineTotal.amountMinor, 0)),
  });

  it('changes quantities through the server and shows its total', async () => {
    const api = mockApi({
      ...session(),
      'GET /cart': () => [200, cart([item('MUG-STONE-BLACK', 1)])],
      'PUT /cart/items/:sku': ({ body }) => [200, cart([item('MUG-STONE-BLACK', (body as { quantity: number }).quantity)])],
    });
    renderPage(<CartPage />, { path: '/cart' });

    const summary = await screen.findByRole('complementary', { name: 'Order summary' });
    expect(within(summary).getByText('$18.00')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Increase quantity' }));
    await waitFor(() => expect(within(summary).getByText('$36.00')).toBeInTheDocument());
    expect(api.find('PUT', '/cart/items/MUG-STONE-BLACK')[0]?.body).toEqual({ quantity: 2 });
  });

  it('blocks checkout while an item can no longer be ordered', async () => {
    mockApi({
      ...session(),
      'GET /cart': () => [200, cart([item('MUG-STONE-BLACK', 1), item('LAMP-TASK', 1, { available: false })])],
    });
    renderPage(<CartPage />, { path: '/cart' });
    expect(await screen.findByText('Some items can no longer be ordered')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Check out' })).toHaveAttribute('aria-disabled', 'true');
  });

  it('tells the customer when prices changed', async () => {
    mockApi({
      ...session(),
      'GET /cart': () => [200, cart([item('MUG-STONE-BLACK', 1, { priceChanged: true, priceWhenAdded: usd(1600) })])],
    });
    renderPage(<CartPage />, { path: '/cart' });
    expect(await screen.findByText('Prices have changed since you added some items')).toBeInTheDocument();
    expect(screen.getByText('was $16.00')).toBeInTheDocument();
  });

  it('invites an empty cart to shop', async () => {
    mockApi({ ...session(), 'GET /cart': () => [200, cart([])] });
    renderPage(<CartPage />, { path: '/cart' });
    expect(await screen.findByText('Your cart is empty')).toBeInTheDocument();
  });
});

describe('sign in', () => {
  it('shows the server’s reason and keeps the email', async () => {
    mockApi({ ...anonymous(), 'POST /auth/login': () => [401, { code: 'INVALID_CREDENTIALS', detail: 'The email or password is wrong.' }] });
    renderPage(<SignInPage />, { path: '/sign-in' });
    await userEvent.type(screen.getByLabelText('Email'), 'ada@example.com');
    await userEvent.type(screen.getByLabelText('Password'), 'not the password');
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByText('The email or password is wrong.')).toBeInTheDocument();
    expect(screen.getByLabelText('Email')).toHaveValue('ada@example.com');
  });

  it('returns to the page that asked for sign-in, but never to another site', async () => {
    const signedIn = session();
    mockApi({ ...anonymous(), 'GET /account': signedIn['GET /account']!, 'POST /auth/login': () => signedIn['POST /auth/refresh']!({} as never) });
    renderPage(<SignInPage />, { path: '/sign-in', url: '/sign-in?next=//evil.example', routes: [at('/', 'Home page')] });
    await userEvent.type(screen.getByLabelText('Email'), 'ada@example.com');
    await userEvent.type(screen.getByLabelText('Password'), 'correct horse battery');
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByText('Home page')).toBeInTheDocument();
  });
});
