import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import axios from 'axios';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { OrderDetail, OrderStatus } from '../../lib/api/types';
import { mockApi, resetSession, session, usd } from '../../test/api';
import { at, renderPage } from '../../test/render';
import { CheckoutPage } from './CheckoutPage';
import { PaymentPage } from './PaymentPage';

afterEach(resetSession);

const cart = {
  id: 'cart',
  subtotal: usd(5400),
  items: [
    {
      id: 'MUG-STONE-BLACK',
      sku: 'MUG-STONE-BLACK',
      productId: 'p1',
      productName: 'Stoneware Mug',
      variantName: 'Black',
      imageUrl: null,
      quantity: 3,
      available: true,
      stock: 'IN_STOCK',
      unitPrice: usd(1800),
      priceWhenAdded: usd(1800),
      priceChanged: false,
      lineTotal: usd(5400),
    },
  ],
};

function order(status: OrderStatus): OrderDetail {
  return {
    id: 'o1',
    orderNumber: 'VY-2026-000042',
    status,
    total: usd(5400),
    lines: [{ sku: 'MUG-STONE-BLACK', productName: 'Stoneware Mug', variantName: 'Black', quantity: 3, unitPrice: usd(1800), lineTotal: usd(5400) }],
    contactEmail: 'ada@example.com',
    shippingAddress: { recipient: 'Ada Lovelace', line1: '12 St James Square', city: 'London', postalCode: 'SW1Y 4JH', countryCode: 'GB' },
    shipment: null,
    history: [{ status: 'PENDING', reason: null, occurredAt: '2026-12-18T10:00:00Z' }],
    createdAt: '2026-12-18T10:00:00Z',
  };
}

async function fillAddress() {
  await userEvent.type(await screen.findByLabelText('Address'), '12 St James Square');
  await userEvent.type(screen.getByLabelText('City'), 'London');
  await userEvent.type(screen.getByLabelText('Postal code'), 'SW1Y 4JH');
  await userEvent.selectOptions(screen.getByLabelText('Country'), 'GB');
}

describe('checkout', () => {
  it('places the order with the displayed total and an idempotency key, then opens payment', async () => {
    const api = mockApi({
      ...session(),
      'GET /cart': () => [200, cart],
      'POST /orders': () => [201, order('PENDING')],
    });
    renderPage(<CheckoutPage />, { path: '/checkout', routes: [at('/orders/:id/payment', 'Payment page')] });

    expect(await screen.findByLabelText('Email for order updates')).toHaveValue('ada@example.com');
    expect(screen.getByLabelText('Full name')).toHaveValue('Ada Lovelace');
    await fillAddress();
    await userEvent.click(screen.getByRole('button', { name: 'Place order' }));

    expect(await screen.findByText('Payment page')).toBeInTheDocument();
    const [placed] = api.find('POST', '/orders');
    expect(placed?.headers['Idempotency-Key']).toMatch(/^[0-9a-f-]{36}$/);
    expect(placed?.body).toEqual({
      expectedTotal: usd(5400),
      contactEmail: 'ada@example.com',
      shippingAddress: {
        recipient: 'Ada Lovelace',
        line1: '12 St James Square',
        line2: null,
        city: 'London',
        region: null,
        postalCode: 'SW1Y 4JH',
        countryCode: 'GB',
      },
    });
  });

  it('reuses the same key when the customer tries again, so no second order is placed', async () => {
    let attempts = 0;
    const api = mockApi({
      ...session(),
      'GET /cart': () => [200, cart],
      'POST /orders': () => (++attempts === 1 ? [503, { code: 'CART_UNAVAILABLE', detail: 'The cart is unavailable. Try again.' }] : [201, order('PENDING')]),
    });
    renderPage(<CheckoutPage />, { path: '/checkout', routes: [at('/orders/:id/payment', 'Payment page')] });
    await fillAddress();
    await userEvent.click(screen.getByRole('button', { name: 'Place order' }));
    expect(await screen.findByText('The cart is unavailable. Try again.')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Place order' }));
    expect(await screen.findByText('Payment page')).toBeInTheDocument();

    const keys = api.find('POST', '/orders').map((call) => call.headers['Idempotency-Key']);
    expect(keys).toHaveLength(2);
    expect(keys[0]).toBe(keys[1]);
  });

  it('asks the customer to review the total when prices changed', async () => {
    mockApi({
      ...session(),
      'GET /cart': () => [200, cart],
      'POST /orders': () => [409, { code: 'PRICE_CHANGED', detail: 'The total changed since the cart was displayed.' }],
    });
    renderPage(<CheckoutPage />, { path: '/checkout' });
    await fillAddress();
    await userEvent.click(screen.getByRole('button', { name: 'Place order' }));
    expect(await screen.findByText(/Prices changed while you were checking out/)).toBeInTheDocument();
  });
});

describe('payment', () => {
  it('waits for the payment to open, pays at the provider and confirms from the order', async () => {
    let status: OrderStatus = 'PAYMENT_PENDING';
    const pay = vi.spyOn(axios, 'post').mockImplementation(async () => {
      status = 'CONFIRMED';
      return { status: 200, data: { status: 'SUCCEEDED' } };
    });
    let notReady = 1;
    mockApi({
      ...session(),
      'GET /orders/:id': () => [200, order(status)],
      'POST /payments': () =>
        notReady-- > 0
          ? [409, { code: 'PAYMENT_NOT_READY', detail: 'The payment is not ready yet.' }]
          : [200, { id: 'pay1', orderId: 'o1', status: 'OPEN', amount: usd(5400), provider: 'simulator', clientSecret: 'secret', checkoutUrl: 'http://localhost:8095/checkout/pay1', payBefore: '2026-12-18T10:30:00Z' }],
      'GET /cart': () => [200, { id: 'cart', items: [], subtotal: usd(0) }],
    });
    renderPage(<PaymentPage />, { path: '/orders/:id/payment', url: '/orders/o1/payment' });

    const button = await screen.findByRole('button', { name: 'Pay $54.00' }, { timeout: 4000 });
    expect(screen.getByText('Test payment')).toBeInTheDocument();
    await userEvent.click(button);

    await waitFor(() => expect(pay).toHaveBeenCalledWith('http://localhost:8095/checkout/pay1', { clientSecret: 'secret', scenario: 'APPROVE' }, expect.anything()));
    expect(await screen.findByText('Thank you. Your order is confirmed.', {}, { timeout: 4000 })).toBeInTheDocument();
  });

  it('lets the customer try again after a decline', async () => {
    vi.spyOn(axios, 'post').mockRejectedValue(
      Object.assign(new axios.AxiosError('declined'), { response: { status: 402, data: { error: 'declined' } } }),
    );
    mockApi({
      ...session(),
      'GET /orders/:id': () => [200, order('PAYMENT_PENDING')],
      'POST /payments': () => [200, { id: 'pay1', orderId: 'o1', status: 'OPEN', amount: usd(5400), provider: 'simulator', clientSecret: 'secret', checkoutUrl: 'http://localhost:8095/checkout/pay1', payBefore: null }],
    });
    renderPage(<PaymentPage />, { path: '/orders/:id/payment', url: '/orders/o1/payment' });
    await userEvent.selectOptions(await screen.findByLabelText('Simulated outcome'), 'DECLINE');
    await userEvent.click(screen.getByRole('button', { name: 'Pay $54.00' }));
    expect(await screen.findByText('The payment was declined')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Pay $54.00' })).toBeEnabled();
  });

  it('explains an order that failed for lack of stock', async () => {
    mockApi({
      ...session(),
      'GET /orders/:id': () => [
        200,
        { ...order('FAILED'), history: [...order('FAILED').history, { status: 'FAILED', reason: 'INVENTORY_UNAVAILABLE', occurredAt: '2026-12-18T10:00:02Z' }] },
      ],
    });
    renderPage(<PaymentPage />, { path: '/orders/:id/payment', url: '/orders/o1/payment' });
    expect(await screen.findByText('We could not complete this order')).toBeInTheDocument();
    expect(screen.getByText(/Some items sold out before we could reserve them/)).toBeInTheDocument();
  });
});
