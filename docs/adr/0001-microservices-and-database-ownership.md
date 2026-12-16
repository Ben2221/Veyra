# ADR 0001: Microservices with one database each

- **Status:** Accepted
- **Date:** 2026-12-16

## Context

The product brief requires independently deployable services. With one small team, a modular monolith would be faster to build and operate. The purpose of Veyra is to demonstrate distributed-systems engineering, so the cost is accepted deliberately.

## Decision

Nine business services behind a gateway, each the only one to access its data. Locally, one PostgreSQL server holds a separate database and role per service, and `CONNECT` is revoked from everyone else.

## Consequences

- PostgreSQL itself enforces the boundary, and a database can move to its own server through configuration alone.
- The shared local server saves memory, but a failure there affects every service at once. Failure tests must stop services, not the database.
- There are no joins across services. Consumers keep small copies of the data they need and accept that the copies lag.
