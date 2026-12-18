import axios from 'axios';
import { ApiError, call, http, idempotencyKey, toApiError } from './client';
import type {
  Account,
  AdjustmentReason,
  AdminOrderDetail,
  AdminPayment,
  Cart,
  Category,
  CheckoutRequest,
  CustomerPayment,
  FulfillmentDetail,
  FulfillmentStatus,
  FulfillmentSummary,
  InventoryHealth,
  NotificationStatus,
  NotificationSummary,
  OrderCounts,
  OrderDetail,
  OrderStatus,
  OrderSummary,
  Page,
  PaymentStatus,
  ProductDetail,
  ProductRequest,
  ProductSales,
  ProductStatus,
  ProductSummary,
  RevenueDay,
  Role,
  SimulatorScenario,
  SkuStock,
  StockLevel,
  TokenResponse,
  Transfer,
  Warehouse,
  WarehouseAddress,
  WarehousePerformance,
} from './types';

/** Leaves out empty values, so that URLs stay short and the server applies its defaults. */
function params(values: Record<string, string | number | boolean | null | undefined>) {
  return Object.fromEntries(Object.entries(values).filter(([, value]) => value !== undefined && value !== null && value !== ''));
}

export const auth = {
  login: (email: string, password: string) =>
    call(http.post<TokenResponse>('/auth/login', { email, password }, { skipAuth: true })),
  register: (body: { email: string; password: string; fullName: string }) =>
    call(http.post<Account>('/auth/register', body, { skipAuth: true })),
  logout: () => call(http.post<void>('/auth/logout', null, { skipAuth: true })),
};

export const account = {
  get: () => call(http.get<Account>('/account')),
  update: (fullName: string) => call(http.put<Account>('/account', { fullName })),
  changePassword: (currentPassword: string, newPassword: string) =>
    call(http.put<void>('/account/password', { currentPassword, newPassword })),
};

export interface ProductQuery {
  q?: string;
  category?: string;
  minPrice?: number;
  maxPrice?: number;
  sort?: string;
  page?: number;
  size?: number;
}

export const catalog = {
  products: ({ q, ...query }: ProductQuery) =>
    call(
      http.get<Page<ProductSummary>>(q ? '/products/search' : '/products', {
        params: params({ q, ...query }),
      }),
    ),
  product: (id: string) => call(http.get<ProductDetail>(`/products/${id}`)),
  categories: () => call(http.get<Category[]>('/categories')),
};

export const cart = {
  get: () => call(http.get<Cart>('/cart')),
  add: (sku: string, quantity: number) => call(http.post<Cart>('/cart/items', { sku, quantity })),
  setQuantity: (sku: string, quantity: number) =>
    call(http.put<Cart>(`/cart/items/${encodeURIComponent(sku)}`, { quantity })),
  remove: (sku: string) => call(http.delete<Cart>(`/cart/items/${encodeURIComponent(sku)}`)),
};

export const orders = {
  /** The key comes from the caller, so that a repeated click or a retry reuses it. */
  place: (key: string, body: CheckoutRequest) =>
    call(http.post<OrderDetail>('/orders', body, { headers: { 'Idempotency-Key': key } })),
  list: (page: number, size = 10) => call(http.get<Page<OrderSummary>>('/orders', { params: { page, size } })),
  get: (id: string) => call(http.get<OrderDetail>(`/orders/${id}`)),
  cancel: (id: string) => call(http.post<OrderDetail>(`/orders/${id}/cancel`)),
};

export const payments = {
  start: (orderId: string) => call(http.post<CustomerPayment>('/payments', { orderId })),
  get: (id: string) => call(http.get<CustomerPayment>(`/payments/${id}`)),
  /**
   * Pays at the provider: here the simulator, which the browser calls directly, as it would call
   * a real provider's page. Veyra learns the outcome from the provider's webhook, not from this.
   */
  payAtProvider: async (payment: CustomerPayment, scenario: SimulatorScenario): Promise<'approved' | 'declined'> => {
    if (!payment.checkoutUrl || !payment.clientSecret) {
      throw new ApiError({ status: 409, code: 'PAYMENT_CLOSED', detail: 'This payment can no longer be paid.' });
    }
    try {
      await axios.post(payment.checkoutUrl, { clientSecret: payment.clientSecret, scenario }, { timeout: 15_000 });
      return 'approved';
    } catch (error) {
      if (axios.isAxiosError(error) && error.response?.status === 402) {
        return 'declined';
      }
      throw toApiError(error);
    }
  },
};

export const admin = {
  customers: (search: string, page: number) =>
    call(http.get<Page<Account>>('/admin/customers', { params: params({ search, page, size: 20 }) })),
  customer: (id: string) => call(http.get<Account>(`/admin/customers/${id}`)),
  setRoles: (id: string, roles: Role[]) => call(http.put<Account>(`/admin/users/${id}/roles`, { roles })),

  products: (query: { q?: string; category?: string; status?: ProductStatus | ''; page: number }) =>
    call(http.get<Page<ProductSummary>>('/admin/products', { params: params({ ...query, size: 20 }) })),
  product: (id: string) => call(http.get<ProductDetail>(`/admin/products/${id}`)),
  createProduct: (body: ProductRequest) => call(http.post<ProductDetail>('/admin/products', body)),
  updateProduct: (id: string, body: ProductRequest) => call(http.put<ProductDetail>(`/admin/products/${id}`, body)),
  archiveProduct: (id: string) => call(http.delete<void>(`/admin/products/${id}`)),

  createCategory: (body: { name: string; slug: string }) => call(http.post<Category>('/admin/categories', body)),
  updateCategory: (id: string, body: { name: string; slug: string }) =>
    call(http.put<Category>(`/admin/categories/${id}`, body)),
  deleteCategory: (id: string) => call(http.delete<void>(`/admin/categories/${id}`)),

  orders: (query: { status?: OrderStatus | ''; needsAttention?: boolean; customerId?: string; page: number; size?: number }) =>
    call(
      http.get<Page<OrderSummary>>('/admin/orders', {
        params: params({ ...query, needsAttention: query.needsAttention || undefined, size: query.size ?? 20 }),
      }),
    ),
  order: (id: string) => call(http.get<AdminOrderDetail>(`/admin/orders/${id}`)),
  retryOrder: (id: string) => call(http.post<AdminOrderDetail>(`/admin/orders/${id}/retry`)),
  refundDelivered: (paymentId: string) => call(http.post<AdminOrderDetail>(`/payments/${paymentId}/refund`)),

  payments: (status: PaymentStatus | '', page: number) =>
    call(http.get<Page<AdminPayment>>('/admin/payments', { params: params({ status, page, size: 20 }) })),
  recordManualRefund: (paymentId: string, refundId: string, reference: string) =>
    call(http.post<void>(`/admin/payments/${paymentId}/refunds/${refundId}/record`, { reference })),

  warehouses: () => call(http.get<Warehouse[]>('/admin/warehouses')),
  createWarehouse: (body: {
    code: string;
    name: string;
    address: WarehouseAddress;
    active: boolean;
    priority: number;
    dailyCapacity: number;
  }) => call(http.post<Warehouse>('/admin/warehouses', body)),
  updateWarehouse: (
    id: string,
    body: { version: number; name: string; address: WarehouseAddress; active: boolean; priority: number; dailyCapacity: number },
  ) => call(http.put<Warehouse>(`/admin/warehouses/${id}`, body)),

  stock: (sku: string) => call(http.get<SkuStock>(`/inventory/${encodeURIComponent(sku)}`)),
  warehouseStock: (warehouseId: string, page: number) =>
    call(http.get<Page<StockLevel>>(`/warehouses/${warehouseId}/inventory`, { params: { page, size: 50 } })),
  adjust: (body: { warehouseId: string; sku: string; quantityDelta: number; reason: AdjustmentReason }) =>
    call(http.post<StockLevel>('/admin/inventory/adjustments', body, { headers: { 'Idempotency-Key': idempotencyKey() } })),
  transfer: (body: { sourceWarehouseId: string; targetWarehouseId: string; sku: string; quantity: number }) =>
    call(http.post<Transfer>('/admin/inventory/transfers', body, { headers: { 'Idempotency-Key': idempotencyKey() } })),
  transfers: (status: Transfer['status'] | '', page: number) =>
    call(http.get<Page<Transfer>>('/admin/inventory/transfers', { params: params({ status, page, size: 20 }) })),
  receiveTransfer: (id: string) => call(http.post<Transfer>(`/admin/inventory/transfers/${id}/receive`)),

  fulfillments: (query: { warehouseId?: string; status?: FulfillmentStatus | ''; orderId?: string; page: number }) =>
    call(http.get<Page<FulfillmentSummary>>('/fulfillment/orders', { params: params({ ...query, size: 20 }) })),
  fulfillment: (id: string) => call(http.get<FulfillmentDetail>(`/fulfillment/orders/${id}`)),
  advanceFulfillment: (id: string, step: 'pick' | 'pack' | 'deliver') =>
    call(http.post<FulfillmentDetail>(`/fulfillment/orders/${id}/${step}`)),
  ship: (id: string, carrier: string, trackingNumber: string) =>
    call(http.post<FulfillmentDetail>(`/fulfillment/orders/${id}/ship`, { carrier, trackingNumber })),

  notifications: (status: NotificationStatus | '', page: number) =>
    call(http.get<Page<NotificationSummary>>('/admin/notifications', { params: params({ status, page, size: 20 }) })),
  notificationsForOrder: (orderId: string) =>
    call(http.get<Page<NotificationSummary>>('/admin/notifications', { params: { orderId, size: 50 } })),
  retryNotification: (id: string) => call(http.post<void>(`/admin/notifications/${id}/retry`)),
};

export interface Range {
  from: string;
  to: string;
}

export const analytics = {
  revenue: (range: Range) => call(http.get<RevenueDay[]>('/admin/analytics/revenue', { params: range })),
  orders: (range: Range) => call(http.get<OrderCounts>('/admin/analytics/orders', { params: range })),
  products: (range: Range, limit = 10) =>
    call(http.get<ProductSales[]>('/admin/analytics/products', { params: { ...range, limit } })),
  /** Stock is always the current one; the range applies to the shortages. */
  inventory: (range: Range, lowStock = 5) =>
    call(http.get<InventoryHealth>('/admin/analytics/inventory', { params: { ...range, lowStock } })),
  fulfillment: (range: Range) =>
    call(http.get<WarehousePerformance[]>('/admin/analytics/fulfillment', { params: range })),
};
