# MVP issue backlog (implement sequentially)

Each issue uses a branch, tests, review and a PR. Issue numbers below are planning labels, not actual GitHub issue IDs.

1. Bootstrap repository and local development. Check installed JDK/Node/Git, select compatible pinned stack versions, scaffold Spring Boot (Maven wrapper) and React/Vite/TypeScript, add minimal health endpoint and frontend connectivity check, document commands and port settings. Configure isolated development PostgreSQL with credentials outside Git; no production data. Acceptance: backend and frontend run, health request succeeds, both projects build/test; README reproducible on Windows.
2. Database foundation. Flyway initial migrations, JPA mappings, ownership and uniqueness constraints. Define recovery/quota reservation approach with ADR before file features. Acceptance: migrations work on fresh PostgreSQL; integration tests prove ownership/uniqueness constraints and root handling.
3. Authentication and security. Secure sessions, CSRF, registration with default quota, login/logout/me, rate limits, initial admin provisioning. Acceptance: registration/login/logout and session rotation work, invalid/duplicate requests handled, user cannot register as admin, inactive or unauthorized requests rejected; CSRF tests.
4. Folder management. CRUD, root listing, nesting, rename/move, cycle prevention (including concurrent moves), reject non-empty deletion. Acceptance: correct ownership and duplicate-name checks.
5. File storage/upload/download. Storage interface, generated keys, streamed I/O, quota reservation, physical capacity, cleanup and reconciliation. Acceptance: upload/download bytes match; unauthorized access and excessive uploads rejected; simulated failure/concurrent upload behavior tested.
6. File metadata and lifecycle. List, rename, move, delete; coordinate storage and database lifecycle. Acceptance: ownership, unique names, move semantics and delete failure recovery proven.
7. Dashboard/activity/quota admin. Authorized log records, counts/usage, admin-only account and quota updates. Acceptance: correct totals and no secrets/private metadata leaked.
8. Frontend feature UI. Login/register, root/folder browser, file actions, dashboard and admin views. Acceptance: user can navigate and upload/download through UI; clear loading/error states, responsive layout, destructive confirmation.
9. Release quality and CI. GitHub Actions builds/tests, real PostgreSQL CI test isolation, security and Windows smoke checks. Acceptance: green builds; tests cover permissions and failure cases.
10. Private Windows deployment. Configure dedicated data path, least-privilege service account, TLS/same-origin routing and Tailscale access; document backups/restore and restart. Acceptance: reach privately from laptop, restart preserves data, no public port forwarding.

Later: search/sharing, monitoring, application deployment, local AI, backups/versioning and multi-server aggregation.
