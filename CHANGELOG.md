# Changelog

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

### Added

- Identity Service: registration, login, rotating refresh tokens with reuse detection, account lockout, roles and audit log.
- Catalog Service: products with variants, categories, full-text search, Redis cache, audit log and sample data.
- API Gateway: routing, token checks, rate limits, correlation IDs and uniform errors.
- Integration tests with Testcontainers, vulnerability scans of every image, and an API check on the running stack.
- Architecture, database, API, event, saga, inventory, security, deployment and testing documentation.
- Eleven architecture decision records. All are accepted except the payment provider.
- JSON Schema contracts for 32 Kafka messages, with a validation script.
- Docker Compose infrastructure: PostgreSQL, Redis (cache and cart), Kafka, Kafka UI, Prometheus, Grafana, Tempo and Mailpit.
- Separate development and production Compose overlays.
- Scripts to generate secrets, create databases and topics, and verify the running stack.
- GitHub Actions workflow that validates contracts and starts the infrastructure.
