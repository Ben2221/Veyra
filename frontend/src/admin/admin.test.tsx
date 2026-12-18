import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it } from 'vitest';
import { RequireRole } from '../app/guards';
import { ColumnChart } from '../components/charts';
import { anonymous, mockApi, resetSession, session, usd } from '../test/api';
import { renderPage } from '../test/render';
import { AdminOrderPage } from './pages/OrderPage';
import { FulfillmentPage } from './pages/FulfillmentPage';

afterEach(resetSession);

describe('admin access', () => {
  it('turns customers away from the admin area', async () => {
    mockApi(session(['CUSTOMER']));
    renderPage(<RequireRole roles={['ADMIN', 'WAREHOUSE_MANAGER']} />, { path: '/admin' });
    expect(await screen.findByText('This area is for staff')).toBeInTheDocument();
  });

  it('sends visitors to sign in', async () => {
    mockApi(anonymous());
    const { router } = renderPage(<RequireRole roles={['ADMIN']} />, { path: '/admin' });
    await waitFor(() => expect(router.state.location.pathname).toBe('/sign-in'));
    expect(router.state.location.search).toBe('?next=%2Fadmin');
  });

  it('lets staff in', async () => {
    mockApi(session(['WAREHOUSE_MANAGER']));
    renderPage(<RequireRole roles={['ADMIN', 'WAREHOUSE_MANAGER']} />, { path: '/admin' });
    await waitFor(() => expect(screen.queryByRole('status')).not.toBeInTheDocument());
    expect(screen.queryByText('This area is for staff')).not.toBeInTheDocument();
  });
});

const adminOrder = (needsAttention: boolean, status = 'DELIVERED') => ({
  customerId: 'c0ffee00-0000-7000-8000-000000000001',
  sagaStep: needsAttention ? 'REFUND' : null,
  needsAttention,
  paymentId: 'pay1',
  refundId: needsAttention ? 'ref1' : null,
  order: {
    id: 'o1',
    orderNumber: 'VY-2026-000042',
    status,
    total: usd(5400),
    lines: [{ sku: 'MUG-STONE-BLACK', productName: 'Stoneware Mug', variantName: 'Black', quantity: 3, unitPrice: usd(1800), lineTotal: usd(5400) }],
    contactEmail: 'ada@example.com',
    shippingAddress: { recipient: 'Ada Lovelace', line1: '12 St James Square', city: 'London', postalCode: 'SW1Y 4JH', countryCode: 'GB' },
    shipment: { carrier: 'UPS', trackingNumber: '1Z999' },
    history: [{ status, reason: null, occurredAt: '2026-12-18T10:00:00Z' }],
    createdAt: '2026-12-18T10:00:00Z',
  },
});

const emptyPage = { items: [], page: 0, size: 20, totalItems: 0, totalPages: 0 };

describe('admin order', () => {
  it('refunds a delivered order only after confirmation', async () => {
    const api = mockApi({
      ...session(['ADMIN']),
      'GET /admin/orders/:id': () => [200, adminOrder(false)],
      'GET /fulfillment/orders': () => [200, emptyPage],
      'GET /admin/notifications': () => [200, emptyPage],
      'GET /admin/warehouses': () => [200, []],
      'POST /payments/:id/refund': () => [202, adminOrder(false, 'REFUND_PENDING')],
    });
    renderPage(<AdminOrderPage />, { path: '/admin/orders/:id', url: '/admin/orders/o1' });

    await userEvent.click(await screen.findByRole('button', { name: 'Refund order' }));
    expect(api.find('POST', '/payments/pay1/refund')).toHaveLength(0);
    await userEvent.click(screen.getByRole('button', { name: 'Refund $54.00' }));
    await waitFor(() => expect(api.find('POST', '/payments/pay1/refund')).toHaveLength(1));
    expect(await screen.findByText('Refund requested.')).toBeInTheDocument();
  });

  it('offers retry and a manual refund for a stopped refund', async () => {
    const api = mockApi({
      ...session(['ADMIN']),
      'GET /admin/orders/:id': () => [200, adminOrder(true, 'REFUND_PENDING')],
      'GET /fulfillment/orders': () => [200, emptyPage],
      'GET /admin/notifications': () => [200, emptyPage],
      'GET /admin/warehouses': () => [200, []],
      'POST /admin/payments/:id/refunds/:refundId/record': () => [204],
    });
    renderPage(<AdminOrderPage />, { path: '/admin/orders/:id', url: '/admin/orders/o1' });

    expect(await screen.findByText('This order’s process has stopped')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Retry step/ })).toBeInTheDocument();
    await userEvent.type(screen.getByLabelText('Reference'), 'Bank transfer 4471');
    await userEvent.click(screen.getByRole('button', { name: 'Record refund' }));
    await waitFor(() => expect(api.find('POST', '/admin/payments/pay1/refunds/ref1/record')[0]?.body).toEqual({ reference: 'Bank transfer 4471' }));
  });
});

describe('fulfillment', () => {
  it('ships a packed order with carrier and tracking number', async () => {
    const packed = {
      id: 'f1',
      orderId: 'o1',
      orderNumber: 'VY-2026-000042',
      warehouseId: 'w1',
      status: 'PACKED',
      recipient: 'Ada Lovelace',
      address: { line1: '12 St James Square', city: 'London', postalCode: 'SW1Y 4JH', countryCode: 'GB' },
      lines: [{ sku: 'MUG-STONE-BLACK', quantity: 3 }],
      shipment: null,
      createdAt: '2026-12-18T10:00:00Z',
      startedAt: '2026-12-18T10:05:00Z',
      packedAt: '2026-12-18T10:10:00Z',
    };
    const api = mockApi({
      ...session(['WAREHOUSE_MANAGER']),
      'GET /admin/warehouses': () => [200, [{ id: 'w1', code: 'EAST-1', name: 'East', address: packed.address, active: true, priority: 1, dailyCapacity: 100, openOrders: 1, version: 0 }]],
      'GET /fulfillment/orders': () => [200, { ...emptyPage, items: [{ id: 'f1', orderId: 'o1', orderNumber: 'VY-2026-000042', warehouseId: 'w1', status: 'PACKED', itemCount: 3, createdAt: packed.createdAt }], totalItems: 1, totalPages: 1 }],
      'GET /fulfillment/orders/:id': () => [200, packed],
      'POST /fulfillment/orders/:id/ship': () => [200, { ...packed, status: 'SHIPPED', shipment: { id: 's1', carrier: 'UPS', trackingNumber: '1Z999', shippedAt: '2026-12-18T11:00:00Z', deliveredAt: null } }],
    });
    renderPage(<FulfillmentPage />, { path: '/admin/fulfillment', url: '/admin/fulfillment?open=f1' });

    await userEvent.type(await screen.findByLabelText('Carrier'), 'UPS');
    await userEvent.type(screen.getByLabelText('Tracking number'), '1Z999');
    await userEvent.click(screen.getByRole('button', { name: 'Mark as shipped' }));
    await waitFor(() => expect(api.find('POST', '/fulfillment/orders/f1/ship')[0]?.body).toEqual({ carrier: 'UPS', trackingNumber: '1Z999' }));
    expect(await screen.findByRole('button', { name: 'Mark as delivered' })).toBeInTheDocument();
  });
});

describe('column chart', () => {
  it('names itself for screen readers and shows a tooltip for the hovered day', () => {
    render(
      <ColumnChart
        label="Net revenue per day"
        formatValue={(value) => `$${value / 100}`}
        formatTick={(value) => `$${value / 100}`}
        data={[
          { key: 'd1', label: 'Dec 1', value: 1800, details: [['Net', '$18']] },
          { key: 'd2', label: 'Dec 2', value: 5400, details: [['Net', '$54']] },
        ]}
      />,
    );
    expect(screen.getByRole('img', { name: 'Net revenue per day' })).toBeInTheDocument();
    fireEvent.mouseEnter(screen.getByLabelText('Dec 2: $54'));
    expect(screen.getByText('$54')).toBeInTheDocument();
  });
});
