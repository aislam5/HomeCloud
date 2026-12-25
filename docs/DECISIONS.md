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
- Separate Windows configurations for local dev and private HTTPS deployment.

Approved bootstrap decisions:

- Build with Java 17, Spring Boot 4.2.1 and Maven 3.9.16 via the Maven Wrapper. The inspected Windows machine has Temurin 17.0.20.1.
- Use Node.js 24 and npm 12 with React and React DOM 19.3.1, TypeScript 5.9.3, Vite 8.4.5, the Vite React plugin 6.3.1 and Vitest 5.1.2. The inspected versions are Node.js 24.20.0 and npm 12.0.2. The npm lockfile records the resolved dependency tree.
- Bind both development servers to loopback and use the Vite proxy to keep browser API requests same-origin. The bootstrap health endpoint reports HTTP application liveness.
- Provision isolated development and test PostgreSQL in issue 2. The bootstrap builds and runs without a database.

Deferred: storage recovery/reservations implementation, exact migration constraints for cross-type names/cycles, production TLS serving, email verification/password recovery, backup implementation, public internet access, distributed services. Record new decisions and trade-offs here; don't silently change the accepted scope.

- [Storage consistency, quota reservations, and recovery](adr/0001-storage-consistency.md) records the proposed runtime protocol for the folder and file issues.
