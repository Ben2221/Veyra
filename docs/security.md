# Security

**Status:** design, except the items listed under [In place now](#in-place-now).

## Authentication

- **Access token:** a JWT signed with ES256, valid for 10 minutes. It contains the user ID, roles, issuer, audience and a key ID. The browser keeps it in memory only.
- **Refresh token:** a random 256-bit value, valid for 14 days. It is sent in an `HttpOnly`, `Secure`, `SameSite=Strict` cookie limited to `/api/v1/auth`. The database stores only its SHA-256 hash.
- **Rotation:** each refresh issues a new token and invalidates the old one. If an old token is used again, it was probably stolen, so every token from that login is revoked.
- **Passwords:** Argon2id, with a minimum length of 12 and a check against common passwords. Login errors and timing do not reveal whether an account exists.

**Known limit:** logging out ends the session, but an access token already issued works until it expires, at most 10 minutes later. Checking every request against a revocation list would make every service depend on Identity.

## Authorization

Both the gateway and each service verify the token against Identity's public keys. A service never trusts a request only because it came from inside the network. Only Identity holds the private key, so no other service can create tokens.

Roles are checked at the endpoint, and ownership in the service layer. When the Order Service calls Cart, it forwards the customer's token and so gains no extra rights.

| Role | Access |
|---|---|
| `CUSTOMER` | Own cart, orders, payments and profile |
| `WAREHOUSE_MANAGER` | Inventory and fulfillment |
| `ADMIN` | All administrative endpoints |

Registration always creates a `CUSTOMER`. The first administrator is created from environment variables at startup.

## Threats

| Threat | Protection |
|---|---|
| Manipulated price | The server recalculates every total |
| Access to another customer's data | Ownership check in every query; tested per endpoint |
| Forged webhook | Signature and timestamp check on the raw body |
| Repeated webhook | Unique provider event ID |
| Password guessing | Rate limits per IP address and per account |
| SQL injection | Bound parameters only; sort fields from a fixed list |
| Cross-site scripting | React escaping, a strict content security policy, no token in browser storage |
| Cross-site request forgery | The API uses a bearer header; the one cookie is `SameSite=Strict` |
| Card data exposure | The card form is hosted by the provider; Veyra never receives the number |
| Secrets in logs | No logging of tokens, passwords, cookies or webhook bodies |
| Vulnerable dependency | Dependency and image scanning in CI, from Phase 2 |

If Redis is down, general rate limiting lets requests through, because it protects capacity. Login rate limiting refuses them, because it protects accounts.

## Audit log

Role changes, price changes, stock adjustments, refunds, warehouse changes and operator recovery actions are recorded with the actor, time, target, and old and new values. The application role will be able to insert and read these rows, but not change or delete them. That requires migrations to run under a separate role, because a table's owner can always change it.

## In place now

- `scripts/init-env.sh` generates random secrets. `.env` is ignored by Git, and Compose refuses to start if a secret is missing.
- Each service has its own database role and cannot connect to other databases.
- Redis requires a password.
- Development ports are bound to `127.0.0.1`. The production overlay publishes none.

These are configured, but have not yet been confirmed on a running stack. See [PROJECT_STATUS.md](../PROJECT_STATUS.md).

## Not yet protected

Kafka, PostgreSQL and Redis traffic is unencrypted, and Kafka has no authentication. That is acceptable only on one development machine. [deployment.md](deployment.md) lists the production requirements.
