# API design

Each service generates an OpenAPI document from its code at `/v3/api-docs`. The gateway does not expose it. This page defines the shared rules.

## Conventions

- Base path `/api/v1`. A breaking change gets a new version.
- JSON in camelCase. Times are ISO 8601 in UTC. Money is `{"amountMinor": 1800, "currency": "USD"}`.
- The user always comes from the access token, never from the request body.
- Requesting another customer's resource returns `404`, so that its existence is not revealed.

## Endpoints

| Area | Method and path | Access | Service |
|---|---|---|---|
| Auth | `POST /auth/register`, `/auth/login`, `/auth/refresh`, `/auth/logout` | Public | Identity |
| Account † | `GET`, `PUT /account`; `PUT /account/password` | Signed in | Identity |
| Customers † | `GET /admin/customers`, `GET /admin/customers/{id}` | Admin | Identity |
| Roles † | `PUT /admin/users/{id}/roles` | Admin | Identity |
| Products | `GET /products`, `/products/{id}`, `/products/search` | Public | Catalog |
| Products | `POST /admin/products`; `PUT`, `DELETE /admin/products/{id}` | Admin | Catalog |
| Products † | `GET /admin/products`, `GET /admin/products/{id}`, including drafts and archived products | Admin | Catalog |
| Categories † | `GET /categories` | Public | Catalog |
| Categories † | `POST /admin/categories`; `PUT`, `DELETE /admin/categories/{id}` | Admin | Catalog |
| Cart | `GET /cart`; `POST /cart/items`; `PUT`, `DELETE /cart/items/{id}` | Customer | Cart |
| Prices † | `GET /variants?sku=...` | Internal; not routed by the gateway | Catalog |
| Orders | `POST /orders`, `GET /orders`, `GET /orders/{id}`, `POST /orders/{id}/cancel` | Customer | Order |
| Orders † | `GET /admin/orders`, `GET /admin/orders/{id}`, `POST /admin/orders/{id}/retry` | Admin | Order |
| Payments | `POST /payments`, `GET /payments/{id}` | Customer | Payment |
| Payments | `POST /payments/{id}/refund` | Admin | Order |
| Payments † | `GET /admin/payments`; `POST /admin/payments/{id}/refunds/{refundId}/record` | Admin | Payment |
| Payments | `POST /payments/webhooks` | Provider signature | Payment |
| Inventory | `GET /inventory/{sku}`, `GET /warehouses/{id}/inventory` | Admin, warehouse | Inventory |
| Inventory | `POST /admin/inventory/adjustments`, `/admin/inventory/transfers` | Admin, warehouse | Inventory |
| Transfers † | `GET /admin/inventory/transfers`; `POST /admin/inventory/transfers/{id}/receive` | Admin, warehouse | Inventory |
| Warehouses † | `GET /admin/warehouses` | Admin, warehouse | Fulfillment |
| Warehouses † | `POST /admin/warehouses`; `PUT /admin/warehouses/{id}` | Admin | Fulfillment |
| Fulfillment | `GET /fulfillment/orders`, `GET /fulfillment/orders/{id}` †; `POST /fulfillment/orders/{id}/pick`, `/pack`, `/ship` | Admin, warehouse | Fulfillment |
| Fulfillment † | `POST /fulfillment/orders/{id}/deliver` | Admin, warehouse | Fulfillment |
| Notifications † | `GET /admin/notifications`, `POST /admin/notifications/{id}/retry` | Admin | Notification |
| Analytics † | `GET /admin/analytics/revenue`, `/orders`, `/products`, `/inventory`, `/fulfillment` | Admin | Analytics |
| Dead letters † | `GET /admin/dead-letters/{service}`, `POST /admin/dead-letters/{service}/replay` | Admin | Every service that consumes messages |

† Added to the brief because a required page or workflow needs it.

### Endpoints with special behaviour

**`POST /orders`** requires an `Idempotency-Key` header containing a UUID and returns `201` with status `PENDING`. Stock has not been checked yet. The client polls `GET /orders/{id}`.

```json
{
  "expectedTotal": { "amountMinor": 3600, "currency": "USD" },
  "contactEmail": "customer@example.com",
  "shippingAddress": {
    "recipient": "Sample Customer", "line1": "1 Example Street", "city": "Springfield",
    "postalCode": "12345", "countryCode": "US"
  }
}
```

The items come from the customer's cart and the prices from Catalog. `line2` and `region` are optional. Refusals are `409 CART_EMPTY`, `409 PRODUCT_UNAVAILABLE` and `409 PRICE_CHANGED`, and `503 CART_UNAVAILABLE` or `503 CATALOG_UNAVAILABLE` if a service is down. In all these cases nothing was stored, so the same key can be used again. Repeating a successful request returns the same order, even if the cart has changed since. The cart is kept until the order is confirmed.

**`POST /orders/{id}/cancel`** returns `202`. The order is `CANCELLATION_PENDING` until its payment is closed, or Fulfillment confirms that it has not shipped. If it was already paid, it becomes `REFUND_PENDING` and finally `REFUNDED`. If it shipped first, it becomes `SHIPPED`. Repeating the call changes nothing. An order that can no longer be cancelled gives `409 INVALID_ORDER_STATE`.

**`GET /admin/orders`** filters by `customerId`, `status` and `needsAttention`. The last one finds orders whose process stopped because a service did not reply or a refund failed. **`POST /admin/orders/{id}/retry`** sends the command of the current step again, or answers `409 NOTHING_TO_RETRY`.

**`GET /orders/{id}`** contains `shipment` with the carrier and tracking number once the order has shipped, and `null` before.

**`POST /fulfillment/orders/{id}/pick`**, **`/pack`**, **`/ship`** and **`/deliver`** must be called in this order. Anything else gives `409 INVALID_FULFILLMENT_STATE`; repeating the last step changes nothing. `/ship` takes `{"carrier": "...", "trackingNumber": "..."}`, and a tracking number that another shipment of the carrier has gives `409 TRACKING_NUMBER_USED`. The ID is that of the fulfillment order, found with `GET /fulfillment/orders?orderId=...`.

**`GET /admin/analytics/...`** accepts `from` and `to`, both whole days in UTC and included. The default is the last 30 days. More than 366 days give `400 INVALID_RANGE`. Amounts are reported per currency and never added across currencies. A refund counts on the day it was made, so the figures of past days do not change.

**`POST /payments`** takes only an `orderId`. It does not decide the amount: the saga has already created the payment with the correct total. The call returns what the browser needs to complete it at the provider. Repeating it returns the same payment. If the saga has not reached that point, it returns `409 PAYMENT_NOT_READY`; the answer for another customer's order is the same.

```json
{
  "id": "0197a1c0-0000-7000-8000-000000000004",
  "orderId": "0197a1c0-0000-7000-8000-000000000001",
  "status": "OPEN",
  "amount": { "amountMinor": 3600, "currency": "USD" },
  "provider": "simulator",
  "clientSecret": "secret_...",
  "checkoutUrl": "http://localhost:8095/checkout/pay_...",
  "payBefore": "2026-12-17T10:30:00Z"
}
```

`clientSecret` and `checkoutUrl` are `null` once the payment is `SUCCEEDED` or `FAILED`. With the simulator, the browser pays by sending `{"clientSecret": "...", "scenario": "APPROVE"}` to `checkoutUrl`. The other scenarios are listed in [testing.md](testing.md#payment-simulator). After paying, the client polls the order.

**`POST /payments/{id}/refund`** refunds a delivered order in full and returns `202`. The gateway sends it to the Order Service, because only that service may move an order to `REFUND_PENDING` ([ADR 0012](adr/0012-admin-refund-through-the-order-service.md)). Any other order gives `409 INVALID_ORDER_STATE`. The payment ID is part of `GET /admin/orders/{id}`.

**`POST /admin/payments/{id}/refunds/{refundId}/record`** takes `{"reference": "..."}`. It completes a failed refund that was made in the provider's dashboard, and sends no money itself.

**`GET /products`** accepts `category` (slug), `minPrice` and `maxPrice` (minor units), and sorts by `name`, `price` or `createdAt`. A product's list price is its cheapest variant. `GET /products/search` adds `q`, which matches words or an exact SKU, and sorts by relevance unless told otherwise. `inStock` tells whether any variant is available.

**`GET /products/{id}`** shows for each variant `stock`: `IN_STOCK`, `LOW_STOCK` (5 or fewer) or `OUT_OF_STOCK`. It counts the warehouse with the most units, because an order is not split. The value follows Inventory with a short delay and is not a promise.

**`PUT /admin/products/{id}`** replaces the product and must contain the `version` that was read. If someone else changed it in between, the answer is `409 VERSION_CONFLICT`. Variants of a published product can be added and changed but not removed, because stock and carts refer to them.

**`GET /cart`** prices every item with the catalogue's current price and adds the subtotal. `priceChanged` is true if the price differs from the one the customer last accepted, and setting the quantity accepts the new one. An item that is no longer sold stays visible with `available: false` and is not counted. The item ID is the SKU. Without Catalog the cart answers `503 CATALOG_UNAVAILABLE`, but items can still be removed. A cart holds at most 50 different items, 99 units of each, in one currency. Each item repeats the catalogue's `stock`, but the cart does not refuse sold-out items.

**`POST /admin/inventory/adjustments`** and **`/transfers`** require an `Idempotency-Key` header containing a UUID. Without it, a repeated request could count one delivery twice. Units that are reserved for orders cannot be removed or transferred: `409 INSUFFICIENT_STOCK`. A transfer takes stock from the source at once and adds it to the target only when it is received. A lost delivery is received and then adjusted with reason `LOST`.

**`DELETE /admin/products/{id}`** archives the product. Past orders still refer to it.

**`POST /payments/webhooks`** verifies the signature over the raw body, stores the event, returns `200` quickly and processes it afterwards. Duplicates also return `200`, otherwise the provider would keep resending them. A missing, wrong or more than 5 minutes old signature gives `400 INVALID_SIGNATURE`.

## Lists

`?page=0&size=20&sort=createdAt,desc`, with a maximum size of 100. Only documented fields can be sorted, and others return `400`.

```json
{ "items": [], "page": 0, "size": 20, "totalItems": 0, "totalPages": 0 }
```

## Errors

Errors follow RFC 9457 with media type `application/problem+json`:

```json
{
  "type": "about:blank",
  "title": "Conflict",
  "status": 409,
  "detail": "The total changed since the cart was displayed.",
  "code": "PRICE_CHANGED",
  "correlationId": "0197a1c0-0000-7000-8000-000000000100",
  "errors": []
}
```

Clients act on `code`, which is stable. `detail` is text for people and may change. `errors` lists invalid fields. Exception names, SQL and stack traces are never returned; the `correlationId` leads to them in the logs.

| Status | Used for |
|---|---|
| `400` | Malformed request or failed validation |
| `401` | Missing, invalid or expired token |
| `403` | Signed in, but the role is not allowed |
| `404` | Not found, or not yours |
| `409` | Conflict with current state |
| `422` | Idempotency key reused with a different request |
| `429` | Rate limited, with `Retry-After` |
| `503` | A required service is unavailable; safe to retry |
