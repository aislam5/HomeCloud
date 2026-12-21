# Decisions

Accepted direction:
- Hybrid cloud storage + homelab platform; file storage MVP first.
- Native Windows development and initial hosting; no Linux server dependency.
- React/TypeScript/Vite + Java/Spring Boot + PostgreSQL; Maven, Flyway, Spring Security, Spring Data JPA, JUnit/Mockito, Vitest and GitHub Actions.
- Monorepo and modular monolith, organized by feature; local filesystem behind a storage interface.
- Public account registration within privately reachable service; permanent deletion for MVP; admin-configurable user quotas.
- REST API and server-side sessions.

Recommended defaults pending implementation review:
- 10 GB default quota, 1 GB single-file limit, 30 min idle session timeout; confirm byte units in code.
- Reject non-empty folder deletion.
- Add GET /auth/csrf to the approved 22 endpoints to support SPA/session CSRF.
- Login by username; choose concrete normalization and error behavior in auth issue.
- Separate Windows configurations for local dev and private HTTPS deployment. Pin compatible Java/Spring Boot/Node versions after inspecting installed tools and official documentation. Current conversation reported Java 17 and Node 24, but verify on the development machine.

Deferred: storage recovery/reservations implementation, exact migration constraints for cross-type names/cycles, production TLS serving, email verification/password recovery, backup implementation, public internet access, distributed services. Record new decisions and trade-offs here; don't silently change the accepted scope.
