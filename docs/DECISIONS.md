# Decisions

Accepted direction:
- Hybrid cloud storage + homelab platform; file storage MVP first.
- Native Windows development and initial hosting; no Linux server dependency.
- React/TypeScript/Vite + Java/Spring Boot + PostgreSQL; Maven, Flyway, Spring Security, Spring Data JPA, JUnit/Mockito, Vitest and GitHub Actions.
- Monorepo and modular monolith, organized by feature; local filesystem behind a storage interface.
- Public account registration within privately reachable service; permanent deletion for MVP; admin-configurable user quotas.
- REST API and server-side sessions.

Recommended defaults pending implementation review:
- Reject non-empty folder deletion.
- Configure production same-origin routing for private HTTPS deployment.

## Authentication decisions

- Registration creates a regular user and a 10,000,000,000-byte quota in one PostgreSQL transaction. Canonical usernames and email addresses are stripped and lowercased with `Locale.ROOT`; the existing unique constraints settle concurrent duplicate writes.
- Login uses username and a Spring Security password encoder with BCrypt. The server retains a session with a 30-minute idle timeout. A successful login rotates the session ID and clears the old CSRF token.
- The default cookie is `Secure`, `HttpOnly`, and `SameSite=Lax`. The `local-dev` profile allows plain HTTP on loopback. The API returns a session-backed CSRF token through `GET /auth/csrf` for the browser to send on unsafe requests.
- Rate limiting gives CSRF session creation, login, and registration separate bounded capacity. Login uses a per-peer and username pair limit with a higher account-wide limit. A later deployment decision can add a trusted proxy policy when the production network path is known.
- Before login, session-backed CSRF uses a short idle timeout and a peer limit on session creation. Registration and initial administrator provisioning hash the password before opening the transaction that inserts the account and quota.
- The first administrator can be provisioned before serving requests using explicit startup settings. Startup refuses to promote a preexisting account or replace its password.

Approved bootstrap decisions:

- Build with Java 17, Spring Boot 4.2.1 and Maven 3.9.16 via the Maven Wrapper. The inspected Windows machine has Temurin 17.0.20.1.
- Use Node.js 24 and npm 12 with React and React DOM 19.3.1, TypeScript 5.9.3, Vite 8.4.5, the Vite React plugin 6.3.1 and Vitest 5.1.2. The inspected versions are Node.js 24.20.0 and npm 12.0.2. The npm lockfile records the resolved dependency tree.
- Bind both development servers to loopback and use the Vite proxy to keep browser API requests same-origin. The bootstrap health endpoint reports HTTP application liveness.
- Provision isolated development and test PostgreSQL in issue 2. The bootstrap builds and runs without a database.

Deferred: email verification/password recovery, backup/versioning as an application feature, public internet access, distributed services. Record new decisions and trade-offs here; don't silently change the accepted scope.

- The upload limit defaults to 1 decimal GB. The multipart destination precedes the file so the server can reserve quota before streaming. [Storage consistency, quota reservations, and recovery](adr/0001-storage-consistency.md)

- Dashboard visible file counts exclude pending deletions, while usage includes them until physical cleanup finishes. Activity responses currently expose empty details to avoid disclosing historical JSON values.
- Administrator writes revalidate the actor while locking actor and target accounts in UUID order. Self-deactivation returns a conflict to preserve an administrator who can manage accounts. Quota decreases must cover committed files and current upload reservations.

- The feature UI uses the existing React stack with hash-based view navigation. Passwords and CSRF tokens stay in memory, and cookies remain controlled by the backend. Native dialogs provide confirmation and keyboard focus behavior. Native download links avoid buffering large files in JavaScript.
- Component tests use React Testing Library 16.3.3, DOM Testing Library 10.4.2, user-event 14.6.15, and jsdom 31.3.0. Their declared peer dependencies support React 19 and the installed Node 24.20.0. The lockfile pins these development dependencies.

- Release browser tests use Playwright 1.66.1 and its pinned Chromium build, compatible with the installed Node 24. Desktop and mobile Chromium projects run serially against the real API and separate PostgreSQL/storage fixtures. GitHub Actions runs Linux integration/E2E and Windows unit/build checks, with official action versions pinned by commit SHA.

## Private Windows deployment decisions

- The production host is the Windows desktop, separate from the development laptop. Production PostgreSQL, application credentials, and private storage are provisioned separately. Storage is an explicit absolute directory outside Git and the immutable release directory.
- The built frontend ships inside the Spring Boot JAR. Tailscale Serve is the exclusive private HTTPS entry point; the application stays on loopback with Secure session cookies and CSRF enabled. Operator setup reserves an unused HTTPS port and preserves existing Ollama and Tailscale routes. No public exposure is part of deployment.
- A boot-triggered Windows Scheduled Task runs under a dedicated non-administrator account using password logon, without an interactive session. Host account/task/Tailscale setup is an operator procedure, never a build or test side effect.
- Releases are immutable and identified by commit and SHA-256. Updates stop the application before selecting a verified release. Rollback must account for database migrations; an old JAR alone cannot undo a schema change.
- Operational backups stop all HomeCloud writers before capturing the database and matching file storage. Restore rehearsals use a fresh isolated database and storage directory. Production desktop and reboot/Tailscale acceptance remain explicit host checks after isolated tests. [Issue #19](https://github.com/aislam5/HomeCloud/issues/19)
