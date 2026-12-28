# Release verification

The release checks exercise the real React frontend, Spring Boot API, and PostgreSQL. Browser tests use generated accounts and files in dedicated test storage.

## Local Windows run

Use Java 17, Node.js 24, npm 12, and PostgreSQL 18. Put `initdb`, `pg_ctl`, `psql`, and `createdb` on PATH. Install frontend dependencies after cloning or changing the lockfile.

```powershell
Set-Location frontend
npm.cmd ci
Set-Location ..
.\scripts\Test-Release.ps1
```

The script creates a new loopback PostgreSQL cluster on an available port, provisions separate non-superuser roles and databases for backend integration and browser tests, then runs backend verification, frontend component tests/build, and Playwright. The cluster is stopped in `finally`, and the launching shell's test connection variables are restored. The disposable directory is printed for inspection.

Playwright installs its Chromium build on the first run. When it is already installed, use `-SkipBrowserInstall`. Existing frontend dependencies are checked with `npm ls --depth=0`. CI always starts with `npm ci`.

The E2E app uses ports `18080` and `15173`, keeping the usual manual review ports `8080` and `5173` available. It uses a separate Vite cache and permits a second Vite instance for this test run. An existing process on a test port causes startup to fail. The configured servers are supervised by Playwright.

## Browser fixture isolation

The packaged backend launcher requires `HOMECLOUD_E2E_DB_URL`, `HOMECLOUD_E2E_DB_USER`, and `HOMECLOUD_E2E_DB_PASSWORD` for a database named `homecloud_e2e` on IPv4 loopback. Before startup, `psql` confirms the connected role owns the database, has no superuser/create-role/create-database privileges, and the database has no user relations.

The Java child receives platform variables and explicit fixture settings. Inherited Spring, JVM, and libpq overrides are excluded. The Playwright configuration deliberately supplies conflicting Spring/JVM connection settings to test this boundary. The backend uses a newly generated private temporary storage directory and an E2E administrator whose password is provided to the test processes.

The backend JAR must be packaged before running `npm.cmd run test:e2e` directly. The local script and Linux CI job handle that ordering. Each new browser run requires a fresh E2E database. The test runner does not clear an existing database.

## Coverage and diagnostics

Each browser scenario runs with desktop and narrow mobile Chromium settings. The scenarios cover registration, login/session restoration/logout, folder and file lifecycle, upload/download byte matching, confirmation dialogs, activity/dashboard, administrator quotas and activation, missing CSRF, and foreign-owner resource denial.

Playwright writes its HTML report to `frontend/playwright-report`, screenshots and failure traces to `frontend/test-results`, and the API log to `frontend/e2e-artifacts/backend.log`. These outputs are ignored by Git. Traces can include fixture credentials and file bytes, so run with disposable test data. GitHub failure artifacts expire after seven days.

```powershell
Set-Location frontend
npm.cmd exec -- playwright show-report
```

## GitHub Actions

`Verify` runs on pull requests, pushes to `main`, and manual dispatch. The Linux job uses PostgreSQL 18, backend integration checks, frontend component/build checks, and Chromium E2E tests. The Windows job checks native backend unit/MVC tests and frontend tests/build. Official actions are pinned to verified commit SHAs, the repository token is read-only, and checkout does not persist credentials.

CI database passwords are public fixture values used only in disposable runner databases. Runtime hosting credentials remain external to the repository. The workflow does not deploy the application.

Storage unit fixtures explicitly assign their temporary root to the running service account. Elevated Windows runners can otherwise create it under the Administrators group. Permission assertions check that ACL grants go only to the service account, including files whose default Windows owner is that privileged group. The provider's ownership and permission checks remain enabled.
