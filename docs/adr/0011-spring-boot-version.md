# ADR 0011: Spring Boot version

- **Status:** Accepted
- **Date:** 2026-12-16

## Context

The brief requires Spring Boot 3.x. The last 3.x line, 3.5, reached the end of free support on 2026-06-30. Its latest release is 3.5.16. New vulnerabilities in it are not fixed without a commercial contract. Supported lines today are 4.0 (until 2026-12-31), 4.1 (until 2027-07-31) and 4.2 (until 2027-12-31).

Source: endoflife.date, read on 2026-12-16.

## Options

| | Spring Boot 3.5 | Spring Boot 4.1 |
|---|---|---|
| Follows the brief | Yes | No |
| Free security updates | No | Yes |
| Examples and tutorials | Very many | Fewer |
| Later effort | Migration of ten services | None soon |

## Decision

Use **Spring Boot 4.1 with Java 25**. This departs from the brief, and the project owner approved it on 2026-12-16. Veyra aims to be production-grade and to follow OWASP guidance, which advises against unsupported components. Moving ten services later costs far more than starting on a supported line. Version 4.1 is preferred over 4.2 because 4.2.0 is the first release of its line. Java 25 is a long-term support release and satisfies "Java 21 or newer LTS".

Nothing in Phase 1 depends on this choice.

## Consequences

- Other libraries must be chosen in versions that support Spring Boot 4.
- Many published examples target 3.x and cannot be copied unchanged.
- Support for 4.1 ends on 2027-07-31, so a move to a later 4.x release must be planned before then.
