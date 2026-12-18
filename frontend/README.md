# Frontend

One React and TypeScript application with two areas:

- **Storefront** (`/`): home, catalogue with filters and sorting, search, product details, cart, checkout, payment, order history, order tracking and profile.
- **Admin** (`/admin`): overview, analytics, products, categories, orders, fulfillment, inventory, warehouses, customers, payments, refunds and emails. Warehouse managers see only the warehouse overview, fulfillment, inventory and warehouses.

Every screen works against the real API through the gateway. [ADR 0014](../docs/adr/0014-one-frontend-behind-nginx.md) explains the main decisions.

## Stack

React 19, TypeScript, Vite, Tailwind CSS 4, React Router, TanStack Query and Axios. Vitest and React Testing Library for component tests, Playwright for end-to-end tests. Exact versions are pinned in `package.json`. Node.js 24.11 or later.

## Running it

Against the Compose stack, which already serves the built application at http://localhost:8000:

```bash
docker compose up -d --build
```

For development with instant reload, start the stack, then:

```bash
cd frontend
npm ci
npm run dev        # http://localhost:5173, forwards /api to http://localhost:8080
```

`VEYRA_GATEWAY` changes where `/api` goes. Sign in as the administrator with `IDENTITY_ADMIN_EMAIL` and `IDENTITY_ADMIN_PASSWORD` from `.env`, or register a customer. With the simulator, the payment page offers each [scenario](../docs/testing.md#payment-simulator); no card is needed.

## Checks

```bash
npm run lint
npm run typecheck
npm test           # component and unit tests
npm run build
npm run e2e        # needs the running stack, see below
```

The end-to-end tests drive a real order through the browser and need the administrator's credentials:

```bash
npx playwright install chromium     # once
E2E_ADMIN_EMAIL=... E2E_ADMIN_PASSWORD=... npm run e2e
```

`E2E_BASE_URL` changes the address (default http://localhost:8000). `E2E_CHANNEL=chrome` uses an installed Chrome instead of downloading a browser. The report, with screenshots of each stage, is written to `playwright-report/`.

## Layout

```text
src/
  app/          Router, providers, route guards, error and not-found pages
  lib/          API client and types, session, formatting, theme
  components/   Design system: buttons, fields, tables, badges, charts, toasts
  store/        Storefront layout, cart state and pages
  admin/        Admin layout, shared filters and pages
  test/         Test helpers: a mocked HTTP adapter and a page renderer
  styles/       Tailwind theme and design tokens for light and dark
public/
  images/products/   Illustrations used by the development seed data
nginx/          Nginx configuration of the image
e2e/            Playwright tests
```

## How it talks to the API

- All calls go to `/api/v1` on the page's own origin. Nginx, or the Vite server in development, forwards them to the gateway.
- The access token is kept in memory. On load, and before any request made when it has less than 30 seconds left, the client asks for a new one with the refresh cookie. Only one refresh runs at a time, because the cookie changes with each refresh and reusing an old one ends the session.
- A `401` triggers one refresh and one retry. Errors are read from the gateway's problem details (`code`, `detail`, `correlationId`, field errors), and error screens show the correlation ID for support.
- Checkout sends an idempotency key that stays the same when the customer retries, so a lost answer never creates a second order.
- Server state lives in TanStack Query. Queries are retried only after network errors and server errors, never after `4xx`.

## Design

A restrained interface with its own palette: warm neutrals, a deep green accent, Geist and Geist Mono. Light and dark themes follow the system setting and can be switched; the choice is remembered. Status colours always come with a label. Chart colours were checked for colour-vision deficiencies in both themes. Motion is limited to short transitions and stops when the system asks for reduced motion.

## Nginx

The image serves the build with a Content-Security-Policy that allows scripts and styles only from its own origin (inline style attributes are allowed, because charts position elements with them), plus `nosniff`, a referrer policy and a permissions policy. Content-hashed assets are cached for a year, and `index.html` is revalidated on each visit. `/api/` is forwarded to the gateway with the client's address in `X-Real-IP`. `PAYMENT_CHECKOUT_ORIGIN` adds the payment page's origin to `connect-src`.

## Known limits

- The cart needs an account; there is no guest cart.
- Product images are URLs. There is no upload.
- Only English and the currencies of the products are shown; dates use the browser's locale.
- Tested in Chrome only, and not on a real phone. Small screens were checked in a desktop browser's mobile viewport.
