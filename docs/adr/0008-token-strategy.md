# ADR 0008: Signed access tokens with rotating refresh tokens

- **Status:** Proposed
- **Date:** 2026-12-16

## Context

Every service must know who is calling, without making Identity a bottleneck or a single point of failure.

## Decision

Short-lived ES256 access tokens, verified locally by the gateway and by each service using published keys. Opaque refresh tokens are stored as hashes, rotated on each use, and revoked as a family if one is reused.

## Alternatives

- **A shared signing secret (HS256):** any service that can verify a token could also create one.
- **Server-side sessions:** immediate revocation, but a lookup on every request in every service.
- **Keycloak:** a good production choice, but the brief requires building an identity service.

## Consequences

- If Identity is down, signed-in users continue until their access token expires.
- An access token cannot be revoked during its 10 minutes.
- Two browser tabs refreshing at once would look like token theft. The frontend must use one shared refresh request, and the server accepts the previous token for a few seconds.
