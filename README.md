# HomeCloud

A self-hosted personal cloud and homelab management platform, starting with private file storage over a home network or Tailscale.

The application runs on native Windows. The frontend provides authentication, file and folder browsing, dashboard/activity views, and administrator controls. The backend initializes its PostgreSQL schema at startup. Follow the [implementation roadmap](docs/ROADMAP.md) for subsequent features.

## Stack
HomeCloud uses React, TypeScript and Vite on the frontend, Java, Spring Boot and Maven on the backend, PostgreSQL with Spring Data JPA and Flyway for persistence, and JUnit and Vitest for tests.

The backend uses Spring Security for session authentication and CSRF protection, plus a local filesystem provider for private storage. GitHub Actions verifies Linux integration/browser behavior and Windows builds/tests.

The backend API supports file and folder operations, dashboard and activity reads, and administrator account and quota controls. See the [API contract](docs/API.md) and the administrator setup below.

## Run locally on Windows

Use PowerShell with JDK 17, Node.js 24, npm 12 and PostgreSQL 18. The first run needs access to Maven Central and the npm registry. The Maven Wrapper downloads Maven automatically. [Set up the native development database](docs/POSTGRESQL.md) before starting the backend.

Start the backend in one PowerShell window from the repository root.

```powershell
$env:HOMECLOUD_DB_URL = 'jdbc:postgresql://127.0.0.1:55432/homecloud_dev'
$env:HOMECLOUD_DB_USER = 'homecloud_dev'
$env:HOMECLOUD_DB_PASSWORD = (Get-Credential -UserName 'homecloud_dev' -Message 'Development PostgreSQL password').GetNetworkCredential().Password
$env:SPRING_PROFILES_ACTIVE = 'local-dev'
Set-Location backend
.\mvnw.cmd spring-boot:run
```

Spring Boot applies the Flyway migrations and validates the schema before serving requests. After the backend stops, clear the password with `Remove-Item Env:HOMECLOUD_DB_PASSWORD` or close the launching shell.

Use the local-dev profile only on loopback. It allows the browser to send the session cookie over local HTTP. The default profile requires HTTPS for the session cookie. See the [authentication API](docs/API.md#authentication-and-sessions) to try registration, login and logout through the Vite proxy.

Start the frontend in a second PowerShell window from the repository root. Run `npm.cmd ci` after cloning or when dependencies change. For routine restarts, run `npm.cmd run dev` from `frontend\`.

```powershell
Set-Location frontend
npm.cmd ci
npm.cmd run dev
```

Open http://127.0.0.1:5173. Create an account, then sign in to browse files, create folders, and upload or download files. Use Overview for usage and recent activity. Administrators also see People for activation and quota changes. In a third window, check the direct API and the same API through the Vite proxy. Both should return JSON with status `UP`.

```powershell
Invoke-RestMethod http://127.0.0.1:8080/api/v1/health
Invoke-RestMethod http://127.0.0.1:5173/api/v1/health
```

Stop Spring Boot with Ctrl+C and reload the frontend. It should show **HomeCloud is unavailable** with a retry action. Restart Spring Boot and retry to confirm recovery.

Both servers bind to loopback. If port 8080 is occupied, set `$env:SERVER_PORT = '8081'` in the backend window before starting Spring Boot and `$env:HOMECLOUD_API_TARGET = 'http://127.0.0.1:8081'` in the frontend window before starting Vite. If port 5173 is occupied, use `npm.cmd run dev -- --port 5174` and open the corresponding URL.

## File storage

The file browser lists folders and files with separate pagination. Open folders or use breadcrumbs to navigate. Rename and move actions open dialogs, and deletion requires confirmation. Downloads stream through the browser. Uploads send the optional destination before the file part. Canceling an upload stops the client request, while a file already committed on the server can still appear after refresh.

The People quota form accepts whole bytes up to JavaScript's safe integer limit, 9,007,199,254,740,991. The backend API accepts larger signed 64-bit limits independently.

Use the authenticated HTTP API to upload and download files. The backend defaults to a `storage` directory relative to its working directory. Set `HOMECLOUD_STORAGE_ROOT` to a dedicated private directory outside the frontend build and any served document roots. Restrict it to the backend service account and use the same location across restarts. Keep each database paired with its own storage directory.

`HOMECLOUD_MAX_UPLOAD_BYTES` defaults to 1,000,000,000 bytes. `HOMECLOUD_DISK_RESERVE_BYTES` defaults to 67,108,864 bytes of free space on the storage volume. Use a volume that supports file locking and atomic rename. [File API contract](docs/API.md#file-uploads-and-downloads)

Before accepting uploads, the provider restricts the configured storage directory to its filesystem owner. POSIX directories use `0700` and new upload files use `0600`. Windows uses an owner-only ACL. Choose a dedicated directory owned by the backend service account. A filesystem that cannot enforce these permissions causes uploads to fail.

## Build and test

Run `.\mvnw.cmd test` from `backend\` for database-independent backend tests. For full verification, [start a disposable test cluster and set the test connection variables](docs/POSTGRESQL.md), then run `.\mvnw.cmd verify` from `backend\` to run both suites and package the application. With the frontend dependencies installed, run `npm.cmd test` and `npm.cmd run build` from `frontend\` to run tests, type-check and bundle the frontend.

For the complete local release suite, run `.\scripts\Test-Release.ps1` from the repository root. It provisions isolated PostgreSQL and storage, runs the existing checks, and exercises desktop/mobile Chromium against the real app. See the [release testing guide](docs/TESTING.md) for prerequisites, diagnostics, and CI behavior.

The Vite proxy is for local development. The [private Windows deployment guide](docs/DEPLOYMENT.md) describes building a JAR that serves the production frontend and API together, boot-time startup, private Tailscale HTTPS, and update, rollback, backup, and restore procedures. Production runs on the Windows desktop with a separate database, credentials, and dedicated storage outside the repository. Production setup is an explicit operator step after isolated verification.

When staging the Maven Wrapper from Windows, use `git add --chmod=+x -- backend/mvnw` to record the executable bit for Unix checkouts.

## Provision the first administrator

For one startup, set `HOMECLOUD_ADMIN_USERNAME`, `HOMECLOUD_ADMIN_EMAIL`, and `HOMECLOUD_ADMIN_PASSWORD` in the backend launch environment. Use an unused username and email and keep the password outside Git and shell history. PowerShell can prompt for it with `(Get-Credential -UserName 'homecloud-admin' -Message 'Initial administrator password').GetNetworkCredential().Password`.

Start the backend normally. Before accepting requests, it creates the first administrator and default quota together. It rejects a conflicting account and leaves an existing matching administrator's credentials intact. Clear the three variables after setup. Public registration always creates a regular user.

## Design sources

- [Engineering notebook](docs/ENGINEERING_NOTEBOOK.md)
- [Requirements](docs/REQUIREMENTS.md)
- [Architecture](docs/ARCHITECTURE.md)
- [Database](docs/DATABASE.md)
- [Native PostgreSQL setup](docs/POSTGRESQL.md)
- [API](docs/API.md)
- [Decisions](docs/DECISIONS.md)
- [Implementation roadmap](docs/ROADMAP.md)
- [Agent instructions](AGENTS.md)
