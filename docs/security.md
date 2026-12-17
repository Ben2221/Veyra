# Security

**Status:** authentication, authorization and audit are implemented in the gateway and in every service.

## Authentication

- **Access token:** a JWT signed with ES256, valid for 10 minutes. It contains the user ID, roles, issuer, audience and a key ID. The browser keeps it in memory only.
- **Refresh token:** a random 256-bit value, valid for 14 days. It is sent in an `HttpOnly`, `Secure`, `SameSite=Strict` cookie limited to `/api/v1/auth`. The database stores only its SHA-256 hash.
- **Rotation:** each refresh issues a new token and invalidates the old one. If an old token is used again, it was probably stolen, so every token from that login is revoked. A replaced token still works for 10 seconds, so that two browser tabs can refresh at once. Someone who steals a token and uses it within those seconds is not detected.
- **Passwords:** Argon2id, with a minimum length of 12 and a check against common passwords. An unknown address, a wrong password and a locked account get the same answer after the same hashing work. Registration does reveal that an address is taken.

**Known limit:** logging out ends the session, but an access token already issued works until it expires, at most 10 minutes later. Checking every request against a revocation list would make every service depend on Identity.

## Authorization

Both the gateway and each service verify the token against Identity's public keys. A service never trusts a request only because it came from inside the network. Only Identity holds the private key, so no other service can create tokens.

Roles are checked at the endpoint, and ownership in the service layer. When the Order Service calls Cart, it forwards the customer's token and so gains no extra rights.

| Role | Access |
|---|---|
| `CUSTOMER` | Own cart, orders, payments and profile |
| `WAREHOUSE_MANAGER` | Inventory and fulfillment, for all warehouses. Can read warehouses but not change them |
| `ADMIN` | All administrative endpoints |

Registration always creates a `CUSTOMER`. The first administrator is created from environment variables at startup.

## Threats

| Threat | Protection |
|---|---|
| Manipulated price | The server recalculates every total |
| Access to another customer's data | Ownership check in every query; tested per endpoint |
| Forged webhook | Signature and timestamp check on the raw body |
| Repeated webhook | Unique provider event ID; a recorded webhook is refused after 5 minutes |
| Very large webhook | Rejected after 64 KiB, because anybody can call that path |
| Payment with a fake provider | The Payment Service has no default provider, and refuses to start with the simulator in the production profile |
| Password guessing | Per address, the gateway allows 10 attempts at once and then one every 6 seconds. Per account, 10 failures in a row lock it for 15 minutes. An attacker can use this to keep an account locked |
| SQL injection | Bound parameters only; sort fields from a fixed list |
| Cross-site scripting | React escaping, a strict content security policy, no token in browser storage |
| Cross-site request forgery | The API uses a bearer header; the one cookie is `SameSite=Strict` |
| Card data exposure | The card form is hosted by the provider; Veyra never receives the number. The client secret is deleted once the payment has ended |
| Secrets and personal data in logs | No logging of tokens, passwords, cookies, webhook bodies, message contents or email addresses |
| Emails and credentials read in transit | In production the Notification Service requires authentication and STARTTLS of its mail server |
| Forged or malformed message | Every payload is validated. Invalid ones go to a dead letter topic. Forging is not prevented until Kafka has authentication |
| Vulnerable dependency | CI scans every image and fails if a high or critical vulnerability has a fix |

If Redis is down, general rate limiting lets requests through, because it protects capacity. Login rate limiting refuses them, because it protects accounts.

## Audit log

Role changes, price changes, stock adjustments, refunds, warehouse changes and operator recovery actions are recorded with the actor, time, target, and old and new values. The application role will be able to insert and read these rows, but not change or delete them. That requires migrations to run under a separate role, because a table's owner can always change it.

Identity records role and password changes, Catalog records every change with old and new prices, Inventory records adjustments and transfers, Order records refunds and retried steps, Payment records refunds made by hand, Fulfillment records warehouse changes and every step of an order, and Notification records repeated emails. Replayed dead letters are recorded by the service concerned; Cart has no database and only logs them. The restriction of the database role is planned for Phase 8.

## Infrastructure

- `scripts/init-env.sh` generates random secrets. `.env` is ignored by Git, and Compose refuses to start if a secret is missing.
- Each service has its own database role and cannot connect to other databases.
- Redis requires a password.
- Development ports are bound to `127.0.0.1`. The production overlay publishes none.

- Health and metrics are on port 9000, which is not published and not routed by the gateway.
- The gateway ignores `X-Forwarded-For`, because clients can forge it. When Nginx is added, it must be configured as a trusted proxy, or all clients will share one rate limit.

CI confirms the database isolation on a running stack.

## Not yet protected

Kafka, PostgreSQL and Redis traffic is unencrypted, and Kafka has no authentication. That is acceptable only on one development machine. [deployment.md](deployment.md) lists the production requirements.
