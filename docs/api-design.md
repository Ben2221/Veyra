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
| Orders | `POST /orders`, `GET /orders`, `GET /orders/{id}`, `POST /orders/{id}/cancel` | Customer | Order |
| Orders † | `GET /admin/orders`, `GET /admin/orders/{id}` | Admin | Order |
| Payments | `POST /payments`, `GET /payments/{id}` | Customer | Payment |
| Payments | `POST /payments/{id}/refund` | Admin | Payment |
| Payments † | `GET /admin/payments` | Admin | Payment |
| Payments | `POST /payments/webhooks` | Provider signature | Payment |
| Inventory | `GET /inventory/{sku}`, `GET /warehouses/{id}/inventory` | Admin, warehouse | Inventory |
| Inventory | `POST /admin/inventory/adjustments`, `/admin/inventory/transfers` | Admin, warehouse | Inventory |
| Warehouses † | `GET`, `POST /admin/warehouses`; `PUT /admin/warehouses/{id}` | Admin | Fulfillment |
| Fulfillment | `GET /fulfillment/orders`; `POST /fulfillment/orders/{id}/pick`, `/pack`, `/ship` | Admin, warehouse | Fulfillment |
| Fulfillment † | `POST /fulfillment/orders/{id}/deliver` | Admin, warehouse | Fulfillment |
| Analytics † | `GET /admin/analytics/...` | Admin | Analytics |

† Added to the brief because a required page or workflow needs it.

### Endpoints with special behaviour

**`POST /orders`** requires an `Idempotency-Key` header and returns `201` with status `PENDING`. Stock has not been checked yet. The client polls `GET /orders/{id}`.

**`POST /payments`** takes only an `orderId`. It does not decide the amount: the saga has already created the payment with the correct total. The call returns what the browser needs to complete it. Repeating it returns the same payment. If the saga has not reached that point, it returns `409 PAYMENT_NOT_READY`.

**`POST /payments/{id}/refund`** is for delivered orders. The order must enter `REFUND_PENDING`, which only the Order Service may decide. How this call reaches the saga is an open design point for Phase 5.

**`GET /products`** accepts `category` (slug), `minPrice` and `maxPrice` (minor units), and sorts by `name`, `price` or `createdAt`. A product's list price is its cheapest variant. `GET /products/search` adds `q`, which matches words or an exact SKU, and sorts by relevance unless told otherwise.

**`PUT /admin/products/{id}`** replaces the product and must contain the `version` that was read. If someone else changed it in between, the answer is `409 VERSION_CONFLICT`. Variants of a published product can be added and changed but not removed, because stock and carts refer to them.

**`DELETE /admin/products/{id}`** archives the product. Past orders still refer to it.

**`POST /payments/webhooks`** verifies the signature over the raw body, stores the event, returns `200` quickly and processes it afterwards. Duplicates also return `200`, otherwise the provider would keep resending them.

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
