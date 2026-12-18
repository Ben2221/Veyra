# Deployment

## Development

Requirements: Docker Engine with Compose v2, and Bash with `curl`. On Windows, use WSL 2 or Git Bash. The stack uses about 4.7 GiB shortly after starting; the container limits add up to about 9.5 GiB. The first start builds the services, which takes several minutes. Java and Maven are not needed for that.

```bash
scripts/init-env.sh        # creates .env with random secrets
docker compose up -d --build
scripts/verify-infra.sh    # tests the infrastructure by behaviour
scripts/verify-api.sh      # tests the API through the gateway
scripts/verify-messages.sh # tests the messages this caused; needs Python with jsonschema
```

| Service | Address | Sign-in |
|---|---|---|
| Storefront and admin | http://localhost:8000, admin at `/admin` | `IDENTITY_ADMIN_EMAIL` and `IDENTITY_ADMIN_PASSWORD` from `.env`, or register |
| API | http://localhost:8080/api/v1, also http://localhost:8000/api/v1 | The same |
| Grafana | http://localhost:3000 | `admin` and `GRAFANA_ADMIN_PASSWORD` from `.env` |
| Prometheus | http://localhost:9090 | None |
| Kafka UI | http://localhost:8090 | None |
| Mailpit, with every email to customers | http://localhost:8025 | None |
| Payment simulator | http://localhost:8095 | Client secret of a payment |
| Tempo | http://localhost:3200 | None; use Grafana |
| PostgreSQL | `localhost:5433` | `veyra_<service>` and its password |
| Redis cache, cart | `localhost:6379`, `localhost:6380` | Password only |
| Kafka | `localhost:29092` | None |

PostgreSQL uses 5433 to avoid a native installation on 5432. All ports can be changed in `.env`.

Stop with `docker compose down`. Adding `-v` also **deletes all data**.

### Troubleshooting

- **`run scripts/init-env.sh` error from Compose:** `.env` is missing or lacks a variable added since. Run the script again; it keeps existing values.
- **The administrator password from `.env` does not work:** it is used only to create the first administrator. Later changes to `.env` have no effect.
- **Password authentication fails after recreating `.env`:** PostgreSQL keeps the passwords from its first start. Restore the old `.env`, or reset with `docker compose down -v`.
- **`bad interpreter` or `\r` errors:** a script has Windows line endings. `.gitattributes` prevents this in a fresh clone.
- **`kafka-init` shows `Exited (0)`:** this is correct. It creates the topics and stops.
- **`payment-service` restarts again and again:** no payment provider is configured. The development overlay sets the simulator; check that `compose.override.yaml` is used.
- **`frontend` fails with `Pool overlaps with other one on this address space`:** the `edge` network's range is taken on this host. Set another `EDGE_SUBNET` in `.env`, and an `EDGE_PROXY_ADDRESS` inside it.
- **Every shopper is rate-limited together:** the gateway does not trust Nginx. `EDGE_PROXY_ADDRESS` must be Nginx's address; `docker compose config` shows both values.
- **The test payment fails with a Content-Security-Policy error in the browser console:** `PAYMENT_CHECKOUT_ORIGIN` of the frontend does not match the simulator's address, for example after changing `PAYMENT_SIMULATOR_HOST_PORT` without recreating the frontend.
- **Orders stay `PENDING`:** check that Inventory runs, then the alerts in Prometheus and the topics ending in `.dlt` in Kafka UI.

## Topology

This is the production target, not something that exists today.

```mermaid
flowchart TB
    Internet --> LB["TLS load balancer"]
    LB --> Nginx["Nginx: frontend files and proxy"]
    Nginx --> GW["API Gateway, 2 or more"]

    subgraph Private["Private network"]
        GW --> Svc["Veyra services, 2 or more each"]
        Svc --> PG[("Managed PostgreSQL<br/>multi-zone")]
        Svc --> RC[("Managed Redis: cart")]
        Svc --> RK[("Managed Redis: cache")]
        Svc --> K{{"Managed Kafka, 3 brokers"}}
        Svc --> T["Tempo"]
        Prom["Prometheus"] --> Svc
        G["Grafana"] --> Prom
        G --> T
    end

    Svc --> Pay["Payment provider"]
    Svc --> Mail["Email provider"]
```

## Single host

```bash
docker compose -f compose.yaml -f compose.prod.yaml up -d
```

This publishes no ports, isolates the data network, rotates logs and always restarts containers. It suits a demonstration server. One host is still a single point of failure. The frontend's Nginx is the entry point, but it stays unpublished until TLS is in front of it in Phase 8: browsers send the `Secure` refresh cookie only over HTTPS, so signing in would not survive a reload.

The Notification Service needs a mail server: set the `SMTP_` variables and `MAIL_FROM` in `.env`. It is the only service with a route to the internet. No real mail server has been tried yet.

**Orders cannot be paid in this setup.** The Payment Service refuses to start in production until a real provider is implemented ([ADR 0009](adr/0009-payment-provider.md)). The other services run without it.

## Cloud requirements

Phase 8 selects a provider and adds step-by-step instructions. Any target must provide:

- **PostgreSQL:** managed, multi-zone, with point-in-time recovery. Services may share a server at first, because the databases are already separate.
- **Kafka:** three brokers, replication factor 3, `min.insync.replicas=2`, TLS and authentication. Each service may access only its own topics.
- **Redis:** separate cache and cart instances, and a replica for the cart.
- **Secrets:** a secret manager, not a `.env` file.
- **Encryption:** TLS for all traffic, including internal traffic.
- **Migrations:** run as a separate step before the new version starts, using a different database role from the application.
- **Releases:** rolling, with readiness checks and graceful shutdown. Migrations must work with both the old and the new version.
- **Recovery:** restoring a backup must be practised. Databases restored to different moments will disagree, so reconciliation between orders, payments and stock is part of the procedure.
