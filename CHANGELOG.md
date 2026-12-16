# Changelog

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

### Added

- Architecture, database, API, event, saga, inventory, security, deployment and testing documentation.
- Eleven architecture decision records. Warehouse allocation, trace storage and the Spring Boot version are accepted; the others are proposed.
- JSON Schema contracts for 32 Kafka messages, with a validation script.
- Docker Compose infrastructure: PostgreSQL, Redis (cache and cart), Kafka, Kafka UI, Prometheus, Grafana, Tempo and Mailpit. It has not been started yet.
- Separate development and production Compose overlays.
- Scripts to generate secrets, create databases and topics, and verify the running stack.
- GitHub Actions workflow that validates contracts and starts the infrastructure. It has not run yet.
