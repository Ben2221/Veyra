// The shapes the gateway returns, as documented in docs/api-design.md. Identifiers are UUID
// strings and instants are ISO-8601 strings in UTC.

export interface Money {
  amountMinor: number;
  currency: string;
}

export interface Page<T> {
  items: T[];
  page: number;
  size: number;
  totalItems: number;
  totalPages: number;
}

export interface FieldError {
  field: string;
  message: string;
}

export type Role = 'CUSTOMER' | 'ADMIN' | 'WAREHOUSE_MANAGER';

export interface TokenResponse {
  accessToken: string;
  tokenType: string;
  expiresIn: number;
}

export interface Account {
  id: string;
  email: string;
  fullName: string;
  roles: Role[];
  createdAt: string;
}

// Catalog

export type ProductStatus = 'DRAFT' | 'ACTIVE' | 'ARCHIVED';
export type StockStatus = 'IN_STOCK' | 'LOW_STOCK' | 'OUT_OF_STOCK';

export interface Category {
  id: string;
  name: string;
  slug: string;
}

export interface ProductSummary {
  id: string;
  name: string;
  status: ProductStatus;
  categorySlug: string;
  fromPrice: Money;
  imageUrl: string | null;
  inStock: boolean;
}

export interface Variant {
  id: string;
  sku: string;
  name: string;
  price: Money;
  stock: StockStatus;
}

export interface ProductImage {
  url: string;
  altText: string;
}

export interface ProductDetail {
  id: string;
  version: number;
  name: string;
  description: string;
  status: ProductStatus;
  category: Category;
  variants: Variant[];
  images: ProductImage[];
}

export interface ProductRequest {
  version: number | null;
  categoryId: string;
  name: string;
  description: string;
  status: ProductStatus;
  currency: string;
  variants: { sku: string; name: string; priceMinor: number }[];
  images: ProductImage[];
}

// Cart

export interface CartItem {
  id: string;
  sku: string;
  productId: string;
  productName: string;
  variantName: string;
  imageUrl: string | null;
  quantity: number;
  available: boolean;
  stock: StockStatus | null;
  unitPrice: Money;
  priceWhenAdded: Money;
  priceChanged: boolean;
  lineTotal: Money;
}

export interface Cart {
  id: string;
  items: CartItem[];
  subtotal: Money;
}

// Orders

export type OrderStatus =
  | 'PENDING'
  | 'INVENTORY_RESERVED'
  | 'PAYMENT_PENDING'
  | 'CONFIRMED'
  | 'PROCESSING'
  | 'SHIPPED'
  | 'DELIVERED'
  | 'CANCELLATION_PENDING'
  | 'CANCELLED'
  | 'FAILED'
  | 'REFUND_PENDING'
  | 'REFUNDED';

export const ORDER_STATUSES: OrderStatus[] = [
  'PENDING',
  'INVENTORY_RESERVED',
  'PAYMENT_PENDING',
  'CONFIRMED',
  'PROCESSING',
  'SHIPPED',
  'DELIVERED',
  'CANCELLATION_PENDING',
  'CANCELLED',
  'FAILED',
  'REFUND_PENDING',
  'REFUNDED',
];

export interface ShippingAddress {
  recipient: string;
  line1: string;
  line2?: string | null;
  city: string;
  region?: string | null;
  postalCode: string;
  countryCode: string;
}

export interface CheckoutRequest {
  expectedTotal: Money;
  contactEmail: string;
  shippingAddress: ShippingAddress;
}

export interface OrderSummary {
  id: string;
  orderNumber: string;
  customerId: string;
  status: OrderStatus;
  total: Money;
  itemCount: number;
  createdAt: string;
}

export interface OrderLine {
  sku: string;
  productName: string;
  variantName: string;
  quantity: number;
  unitPrice: Money;
  lineTotal: Money;
}

export interface OrderHistoryEntry {
  status: OrderStatus;
  reason: string | null;
  occurredAt: string;
}

export interface OrderDetail {
  id: string;
  orderNumber: string;
  status: OrderStatus;
  total: Money;
  lines: OrderLine[];
  contactEmail: string;
  shippingAddress: ShippingAddress;
  shipment: { carrier: string; trackingNumber: string } | null;
  history: OrderHistoryEntry[];
  createdAt: string;
}

export interface AdminOrderDetail {
  customerId: string;
  sagaStep: string | null;
  needsAttention: boolean;
  paymentId: string | null;
  refundId: string | null;
  order: OrderDetail;
}

// Payments

export type PaymentStatus = 'REQUESTED' | 'OPEN' | 'SUCCEEDED' | 'FAILED';
export type PaymentFailureReason = 'ATTEMPTS_EXHAUSTED' | 'EXPIRED' | 'CANCELLED' | 'PROVIDER_REJECTED';

export interface CustomerPayment {
  id: string;
  orderId: string;
  status: PaymentStatus;
  amount: Money;
  provider: string;
  clientSecret: string | null;
  checkoutUrl: string | null;
  payBefore: string | null;
}

export interface AdminPayment {
  id: string;
  orderId: string;
  customerId: string;
  status: PaymentStatus;
  amount: Money;
  provider: string;
  providerPaymentId: string | null;
  failureReason: PaymentFailureReason | null;
  paidAt: string | null;
  createdAt: string;
}

/** What the payment simulator does when the customer pays. Stands in for a provider's test cards. */
export type SimulatorScenario =
  | 'APPROVE'
  | 'DECLINE'
  | 'APPROVE_WITHOUT_WEBHOOK'
  | 'APPROVE_WITH_REPEATED_WEBHOOK'
  | 'APPROVE_BUT_REJECT_FIRST_REFUND';

// Inventory

export interface StockLevel {
  id: string;
  warehouseId: string;
  sku: string;
  onHand: number;
  reserved: number;
  available: number;
  version: number;
}

export interface SkuStock {
  sku: string;
  onHand: number;
  reserved: number;
  available: number;
  warehouses: StockLevel[];
}

export type AdjustmentReason = 'RECEIVED' | 'COUNT_CORRECTION' | 'DAMAGED' | 'LOST' | 'RETURNED';

export interface Transfer {
  id: string;
  sku: string;
  sourceWarehouseId: string;
  targetWarehouseId: string;
  quantity: number;
  status: 'IN_TRANSIT' | 'RECEIVED';
  dispatchedAt: string;
  receivedAt: string | null;
}

// Fulfillment

export interface WarehouseAddress {
  line1: string;
  line2?: string | null;
  city: string;
  region?: string | null;
  postalCode: string;
  countryCode: string;
}

export interface Warehouse {
  id: string;
  code: string;
  name: string;
  address: WarehouseAddress;
  active: boolean;
  priority: number;
  dailyCapacity: number;
  openOrders: number;
  version: number;
}

export type FulfillmentStatus = 'ASSIGNED' | 'PICKING' | 'PACKED' | 'SHIPPED' | 'DELIVERED' | 'CANCELLED';

export interface FulfillmentSummary {
  id: string;
  orderId: string;
  orderNumber: string;
  warehouseId: string;
  status: FulfillmentStatus;
  itemCount: number;
  createdAt: string;
}

export interface FulfillmentDetail {
  id: string;
  orderId: string;
  orderNumber: string;
  warehouseId: string;
  status: FulfillmentStatus;
  recipient: string;
  address: WarehouseAddress;
  lines: { sku: string; quantity: number }[];
  shipment: {
    id: string;
    carrier: string;
    trackingNumber: string;
    shippedAt: string | null;
    deliveredAt: string | null;
  } | null;
  createdAt: string;
  startedAt: string | null;
  packedAt: string | null;
}

// Notifications

export type NotificationStatus = 'PENDING' | 'SENT' | 'FAILED';

export interface NotificationSummary {
  id: string;
  orderId: string;
  type: string;
  status: NotificationStatus;
  attempts: number;
  lastError: string | null;
  createdAt: string;
  sentAt: string | null;
}

// Analytics

export interface RevenueDay {
  date: string;
  currency: string;
  orders: number;
  grossMinor: number;
  refundedMinor: number;
  netMinor: number;
}

export interface OrderCounts {
  placed: number;
  paid: number;
  confirmed: number;
  shipped: number;
  delivered: number;
  cancelled: number;
  failed: number;
  refunded: number;
  failureReasons: Record<string, number>;
}

export interface ProductSales {
  sku: string;
  productId: string;
  name: string;
  currency: string;
  unitsSold: number;
  revenueMinor: number;
  unitsRefunded: number;
}

export interface InventoryHealth {
  skus: number;
  unitsOnHand: number;
  unitsReserved: number;
  lowStock: { sku: string; name: string; onHand: number; reserved: number; available: number }[];
  shortages: { sku: string; name: string; orders: number }[];
}

export interface WarehousePerformance {
  warehouseId: string;
  code: string;
  name: string;
  active: boolean;
  dailyCapacity: number;
  openOrders: number;
  shipped: number;
  delivered: number;
  medianHoursToShip: number | null;
  slowestTenthHoursToShip: number | null;
  medianHoursInTransit: number | null;
}
