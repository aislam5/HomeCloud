# Architecture

## Context
Windows development laptop -> GitHub (source control/CI).
Windows desktop -> React frontend, Spring Boot API, PostgreSQL and local filesystem. Private remote access via Tailscale. Ollama is available independently; AI integration is not an MVP dependency.

## Application architecture
Browser -> same-origin HTTP(S) frontend/API -> Spring Security -> controllers -> services -> repositories (PostgreSQL) or storage provider (filesystem).
Use the Vite development proxy for API requests. Production packages the built frontend into the Spring Boot JAR, with Tailscale Serve providing private HTTPS to the loopback application. Static page/assets and API requests share one origin. A dedicated, unused Tailscale HTTPS port keeps existing Ollama routes intact. The production desktop uses its own database, credentials, and storage outside Git; the development laptop remains separate. See the [deployment guide](DEPLOYMENT.md).

Modular monolith organized by feature: auth, users, files, folders, storage, dashboard, activity, config and common. Each feature owns its business logic, DTOs, repositories and tests where appropriate. Controllers remain thin. Services enforce authorization and invariants, repositories access metadata. A storage interface abstracts physical file operations. The frontend uses typed API calls, feature components and routing; it never receives absolute storage paths.

The React UI groups authentication, files, dashboard, activity, and administrator components by feature. Hash navigation selects views without a routing dependency. The shared API client uses same-origin cookies, caches the session's CSRF token in memory, and resets it on authentication changes. Requests from a previous session cannot clear a newer session. Read requests are canceled when views unmount, and uploads expose cancellation. Downloads use native links to stream through the browser.

## Upload lifecycle
Authenticate and check CSRF -> read the optional destination and file headers -> reserve quota atomically -> stream into a temporary file using a server-generated key -> validate the closing multipart boundary -> atomically rename the staged file -> commit metadata and release the reservation -> return 201.
PostgreSQL records upload intent before disk writes. The reconciliation worker claims the same filesystem lock as the upload, checks the reservation in PostgreSQL, then removes incomplete bytes. No database transaction stays open while file bytes are streaming. Downloads are owner-scoped and expose committed files. File deletion records intent, hides pending files, removes physical bytes, then releases metadata and quota in a short transaction. [Storage ADR](adr/0001-storage-consistency.md)

## Security

Dashboard and activity reads are scoped to the session account. Administrator endpoints list public account fields and change activation and quotas. Administrator writes lock actor and target users in UUID order, recheck authorization, then acquire quota locks as needed. Account and quota activity belongs to the acting administrator. Folder and file activity commits with each operation. Historical activity details are excluded from public queries.
Session cookie (HttpOnly, Secure in deployment, suitable SameSite policy); rotate session on login, invalidate on logout, require CSRF tokens for unsafe methods. Explicitly authorize each resource by authenticated principal, including destination folders and admin-only actions. Inactive accounts may not log in or continue using a valid session. Avoid path traversal, malicious filenames, executables served inline, and quota races. Force downloads as attachments. Restrict network and OS account privileges; keep secrets external.

## Testing / deployment
Unit tests for rules, integration tests with real PostgreSQL for constraints and concurrency, API security tests, frontend tests, smoke test on Windows. CI builds and tests; automated deployment is later. Use a separate disposable test database, not production data. Back up data before destructive schema changes.

GitHub Actions runs Linux PostgreSQL integration and Chromium E2E checks alongside Windows unit/build checks. Browser tests start the packaged API and a separate Vite instance on test-only ports. The launcher validates a fresh owned test database and passes a restricted environment to the Java child. Local Windows verification provisions and stops its own PostgreSQL cluster. [Release testing guide](TESTING.md)
