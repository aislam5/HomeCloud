# Architecture

## Context
Windows development laptop -> GitHub (source control/CI).
Windows desktop -> React frontend, Spring Boot API, PostgreSQL and local filesystem. Private remote access via Tailscale. Ollama is available independently; AI integration is not an MVP dependency.

## Application architecture
Browser -> same-origin HTTP(S) frontend/API -> Spring Security -> controllers -> services -> repositories (PostgreSQL) or storage provider (filesystem).
Use the Vite development proxy for API requests and a same-origin production arrangement. Select the concrete production serving/TLS strategy later; do not expose the development server publicly.

Modular monolith organized by feature: auth, users, files, folders, storage, dashboard, activity, config and common. Each feature owns its business logic, DTOs, repositories and tests where appropriate. Controllers remain thin. Services enforce authorization and invariants, repositories access metadata. A storage interface abstracts physical file operations. The frontend uses typed API calls, feature components and routing; it never receives absolute storage paths.

## Upload lifecycle
Authenticate -> validate destination and size -> reserve quota atomically -> stream into a temporary file using a server-generated key -> validate actual byte count -> finalize file -> persist/commit metadata and release reservation -> return 201.
Define and implement a recovery protocol before shipping: filesystem operations cannot participate in PostgreSQL transactions. A crash may leave temporary/orphaned files; reconciliation must safely resolve these, including concurrent requests. Downloads expose only committed files. Do not hold DB transactions open across long uploads. Deletion needs a comparable failure/retry strategy.

## Security
Session cookie (HttpOnly, Secure in deployment, suitable SameSite policy); rotate session on login, invalidate on logout, require CSRF tokens for unsafe methods. Explicitly authorize each resource by authenticated principal, including destination folders and admin-only actions. Inactive accounts may not log in or continue using a valid session. Avoid path traversal, malicious filenames, executables served inline, and quota races. Force downloads as attachments. Restrict network and OS account privileges; keep secrets external.

## Testing / deployment
Unit tests for rules, integration tests with real PostgreSQL for constraints and concurrency, API security tests, frontend tests, smoke test on Windows. CI builds and tests; automated deployment is later. Use a separate disposable test database, not production data. Back up data before destructive schema changes.
