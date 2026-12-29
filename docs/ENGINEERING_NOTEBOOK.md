# HomeCloud engineering notebook

Use this notebook to trace a request through the code, understand why the pieces are organized this way, and review what changed in each milestone. The [architecture](ARCHITECTURE.md), [API contract](API.md), [database design](DATABASE.md), and [decision records](DECISIONS.md) hold the detailed specifications.

## What runs today

The React UI supports registration, sign-in, file and folder browsing, uploads and downloads, dashboard and activity views, and administrator controls. The backend runs Flyway and validates the PostgreSQL schema at startup. Same-origin session cookies identify the account, and CSRF headers protect writes.

```mermaid
flowchart LR
    Browser[React page in browser] -->|GET /api/v1/health| Vite[Vite dev server on port 5173]
    Vite -->|Forwards API request| API[Spring Boot on port 8080]
    API -->|Returns 200 and status UP| Vite
    API -.->|Flyway migration and Hibernate validation at startup| DB[(PostgreSQL)]
```

1. `App.tsx` shows a checking state and calls `checkHealth.ts` using a relative URL. The browser contacts the same origin that served the page.
2. Vite forwards `/api/v1/` to Spring Boot. Both servers bind to loopback during local development.
3. `HealthController.java` returns `{"status":"UP"}`. The frontend validates the response and shows whether the backend is reachable. The request times out after five seconds and can be canceled when the component unmounts.
4. With the database foundation, Spring Boot needs a reachable PostgreSQL database to start. Flyway applies pending schema changes, then Hibernate checks that the Java mappings fit the schema. Once the server is running, the health handler answers without querying PostgreSQL. An `UP` response proves the HTTP process can answer. A database readiness check would answer a different operational question.

The production artifact adds the following serving path. Its packaged application is verified in isolated environments; desktop installation and private HTTPS acceptance remain operator steps.

```mermaid
flowchart LR
    Laptop[Authorized tailnet browser] -->|Private HTTPS| Serve[Tailscale Serve on desktop]
    Serve -->|Loopback HTTP| Jar[Packaged React UI and Spring Boot API]
    Jar --> ProdDB[(Separate production PostgreSQL)]
    Jar --> Files[Dedicated private storage outside Git]
    Task[Boot task under dedicated account] --> Supervisor[HomeCloud supervisor]
    Supervisor --> Jar
```

## How the planned system fits together

HomeCloud is designed as a **modular monolith**. One Spring Boot application hosts the backend, with code grouped by feature such as users, folders, files, and activity. As those features land, controllers will translate HTTP requests and responses, services will apply business rules and permissions, and repositories will read and write PostgreSQL. DTOs define what crosses the API boundary. For example, a user response can include a username while keeping the password hash inside the backend.

PostgreSQL holds the file's owner, display name, folder, and size. The storage provider manages its bytes using a server-generated key. The storage key is independent of the display name and the public file ID. A future rename can update metadata without moving the bytes on disk.

An upload uses a short database transaction to reserve quota, streams to temporary storage, and commits metadata in a second transaction. If the process stops after moving the bytes but before committing, the reservation still exists. The recovery worker uses the same filesystem lock and checks the reservation before cleaning up. [Storage ADR](adr/0001-storage-consistency.md)

## Change history

### PR #20 inline review follow-up

The [deployment review](https://github.com/aislam5/HomeCloud/pull/20) identified gaps in direct production startup validation, Windows launcher paths/permissions, task identity checks, startup diagnostics, and release verification. The fixes preserve the existing packaged application, private Tailscale entry point, and operator-run installation design. No dependencies are added.

| Files | Contribution |
| --- | --- |
| `config/ProductionConfiguration.java`, `ProductionConfigurationTest.java` | Inspect storage ancestors using no-follow basic attributes, rejecting Windows junctions as well as symbolic links; check resolved Git ancestry. Validate SameSite, cookie-only tracking, disabled servlet multipart parsing, nonblank passwords, database URL/path/port and local storage before datasource creation. Tests include a real Windows junction, missing storage tails, unsafe overrides and accepted settings. |
| `scripts/deployment/Start-HomeCloud.ps1`, `Register-HomeCloudTask.ps1` | Harden configuration/artifact paths and configuration-directory permissions; retain bounded JVM startup diagnostics and supervision through logging failures; validate a dedicated local task account and quote normalized paths safely. |
| `scripts/Build-Deployment.ps1` | Discover the single packaged JAR independently of the Maven version and write UTF-8 release JSON without a PowerShell 5.1 BOM. |
| `scripts/deployment/Test-DeploymentLauncher.ps1`, `Test-TaskRegistration.ps1`, `scripts/Test-Deployment.ps1` | Exercise launcher rejection/failure cases, mocked account/task validation and packaged application behavior. The deployment harness checks checksum syntax, SameSite and private classpath-file denial, and restores with the documented ownership/privilege flags. Launcher and deployment fixtures are cleaned by default, with `-KeepFixture` for inspection; task tests always remove their mock fixture. |
| `.github/workflows/verify.yml` | Run the mocked task-registration checks alongside existing launcher validation in Windows CI. |
| `docs/DEPLOYMENT.md`, `TESTING.md`, `PROJECT_STATUS.md`, this notebook | Explain the updated startup flow, diagnostics, fixture cleanup, verification evidence and remaining desktop checks. |

Startup validates the external configuration and selected artifact before creating Java. Direct production-profile startup independently validates effective Spring settings and storage ancestry before database initialization. This closes the junction bypass even when the PowerShell launcher is bypassed. The supervisor retains its exclusive lease and drains both JVM output streams while the child runs; bounded logs preserve failures that happen before application logging initializes.

The optional asset-cache/favicon suggestion is deferred: the existing security cache headers and favicon response are acceptable for the private MVP, as the review explicitly allows. Keeping the current behavior avoids adding a separate cache policy in this deployment correction.

Verification passed on Windows PowerShell 5.1 in separate feature worktrees: the deployment build ran 40 frontend tests/build and 17 backend tests, including all five production-configuration tests and the actual junction case. Release JSON was BOM-free and both manifests matched the JAR hash. The packaged deployment harness verified anonymous `401` and signed-in `403` private-file denial, CSRF and Secure/HttpOnly/SameSite=Lax cookies, upload/restart byte persistence, and matching download bytes after backup/restore with `--no-owner --no-privileges`. Its owned PostgreSQL server stopped and its fixture was removed. Launcher tests passed parent ACL/junction rejection, lock contention, rotation, transient log-lock recovery and both output streams; mocked task tests passed account and quoting checks without host changes. An initial anonymous-denial assertion expected `403`; verification exposed the existing `401` contract, and the final test checks both anonymous and authenticated denial. Independent final review found no blockers and the diff check passed. [Exact commands and limitations](PROJECT_STATUS.md#pr-20-inline-review-follow-up).

Production desktop task registration, cold reboot, Tailscale HTTPS and Ollama checks remain separate operator acceptance steps. For manual verification, run the installed launcher with `-ValidateOnly` under the dedicated account and then follow the desktop acceptance procedure, inspecting the JVM startup logs on failure. No commit, push or deployment was performed.

### 1. Bootstrap the frontend and backend

**What changed.** The first milestone connected a React page to one Spring Boot endpoint and established local Windows build and test commands. The health request is a small way to verify the route from browser to backend while later features are still being built. [Issue #1](https://github.com/aislam5/HomeCloud/issues/1) · [PR #2](https://github.com/aislam5/HomeCloud/pull/2)

| Files | What to look for |
| --- | --- |
| [`frontend/index.html`](../frontend/index.html), [`main.tsx`](../frontend/src/main.tsx), [`App.tsx`](../frontend/src/App.tsx) | The browser entry point, React mount, and the UI states for the connectivity check. |
| [`checkHealth.ts`](../frontend/src/health/checkHealth.ts), [`checkHealth.test.ts`](../frontend/src/health/checkHealth.test.ts) | The API URL, response validation, timeout and cancellation behavior, and the tests for successful and failed requests. |
| [`vite.config.ts`](../frontend/vite.config.ts) | Local bind address, port and API forwarding. Relative URLs keep the browser on the frontend's origin. |
| [`HomeCloudApplication.java`](../backend/src/main/java/com/homecloud/HomeCloudApplication.java), [`HealthController.java`](../backend/src/main/java/com/homecloud/health/HealthController.java), [`HealthResponse.java`](../backend/src/main/java/com/homecloud/health/HealthResponse.java) | The backend entry point, HTTP handler and JSON response shape. |
| [`HealthControllerTest.java`](../backend/src/test/java/com/homecloud/health/HealthControllerTest.java) | The HTTP contract, including the response body, allowed method and supported format. |
| [`pom.xml`](../backend/pom.xml), [`package.json`](../frontend/package.json), [`package-lock.json`](../frontend/package-lock.json), [`tsconfig.json`](../frontend/tsconfig.json) | Backend and frontend build setup, dependency resolution, and TypeScript checks. The Maven Wrapper scripts and properties pin the Maven version for the backend. |
| [`README.md`](../README.md), [`.env.example`](../.env.example), [`.gitignore`](../.gitignore), [`.gitattributes`](../.gitattributes), [design docs](.) | Local commands and example configuration, Git handling of local/generated files and line endings, and the documented product and API boundaries. |

**Try tracing it.** Follow `/api/v1/health` from `checkHealth.ts` through `vite.config.ts` to the Java controller. Run both servers using the README, then stop the backend and reload the page. Which code decides what the user sees after the request fails?

### 2. Add the database foundation

**What changed.** Spring Boot now starts with a PostgreSQL connection, runs a versioned migration, and maps five tables to Java classes. Development and integration tests use separate local PostgreSQL clusters. [Issue #3](https://github.com/aislam5/HomeCloud/issues/3) · [PR #4](https://github.com/aislam5/HomeCloud/pull/4)

| Files | What to look for |
| --- | --- |
| [`pom.xml`](../backend/pom.xml), [`application.properties`](../backend/src/main/resources/application.properties), [`.env.example`](../.env.example) | The JPA, JDBC, and Flyway dependencies, environment-based connection settings, Hibernate validation, and the Maven integration test configuration. |
| [`V1__initial_schema.sql`](../backend/src/main/resources/db/migration/V1__initial_schema.sql) | The `users`, `folders`, `files`, `storage_quotas`, and `activity_logs` tables and their constraints. Flyway records which version was applied so a restart can use the existing schema. |
| [`UserAccount.java`](../backend/src/main/java/com/homecloud/users/UserAccount.java), [`Folder.java`](../backend/src/main/java/com/homecloud/folders/Folder.java), [`StoredFile.java`](../backend/src/main/java/com/homecloud/files/StoredFile.java), [`StorageQuota.java`](../backend/src/main/java/com/homecloud/storage/StorageQuota.java), [`ActivityLog.java`](../backend/src/main/java/com/homecloud/activity/ActivityLog.java) | JPA maps these Java classes to the five tables. Compare their fields with the migration to see which values are stored and how they are represented. |
| [`DatabaseFoundationIT.java`](../backend/src/test/java/com/homecloud/database/DatabaseFoundationIT.java), [`HealthControllerTest.java`](../backend/src/test/java/com/homecloud/health/HealthControllerTest.java) | The integration suite checks real PostgreSQL constraints and saves and reloads entities through JPA. The health test now loads only the MVC layer, so it can check HTTP behavior without starting a database. |
| [`.gitignore`](../.gitignore), [`README.md`](../README.md), [`POSTGRESQL.md`](POSTGRESQL.md) | The ignore rule distinguishes Java source in the `storage` package from local storage data. The guides explain how to run the app and use disposable test data. |
| [`DATABASE.md`](DATABASE.md), [`DECISIONS.md`](DECISIONS.md), [storage ADR](adr/0001-storage-consistency.md), [`PROJECT_STATUS.md`](PROJECT_STATUS.md) | The recorded naming policy, transaction and recovery proposal, and verification results. |

**Why these are database rules.** A database constraint is an invariant, a rule every successful write must satisfy. For example, suppose Alice owns a file and a request tries to set its folder to one owned by Bob. A foreign key on the folder ID alone could accept the write because Bob's folder exists. HomeCloud uses `(owner_id, folder_id)` together, so PostgreSQL rejects the invalid combination. This protects the stored relationship. A future service still has to check that the signed-in caller is allowed to make the request.

**Why root and concurrency matter.** A file in the root has a `NULL` folder ID. Ordinary SQL uniqueness can let multiple rows through when part of the key is `NULL`. The migration uses `NULLS NOT DISTINCT` so two simultaneous inserts for the same owner's root name cannot both commit. Separate constraints on the files and folders tables cover same-type conflicts. The proposed transaction protocol handles collisions across the two tables and cycles spanning multiple folders.

**What was verified.** `./mvnw.cmd -B clean verify` passed 3 HTTP tests and 5 integration tests on a fresh PostgreSQL 18.6 cluster. The tests check repeat startup, JPA round trips, rejected cross-owner writes, and concurrent duplicate inserts. `npm.cmd test` passed all 14 tests, `npm.cmd run build` succeeded, and direct and proxied liveness returned HTTP 200. [Verification details](PROJECT_STATUS.md)

**Try reasoning through a change.** If two requests both check that `notes.txt` is free before either request inserts it, both checks can pass. Decide where to enforce the rule, what error to return for the losing request, and how to write a two-connection test that demonstrates the race.

### Database foundation review follow-up

The review found two separate questions worth testing. Does a fresh database get the right schema? Does the application reach it the same way it will when you run HomeCloud? The earlier suite used a real database through a test-specific connection. The updated suite uses Spring Boot's normal Hikari connection pool and bundled configuration, while taking credentials only from the dedicated test settings. It checks the database identity and that it is empty before Flyway runs. The test for concurrent inserts uses a transaction-local timeout so a reused pooled connection does not inherit it.

| Files | What changed and why |
| --- | --- |
| [`V2__harden_storage_metadata.sql`](../backend/src/main/resources/db/migration/V2__harden_storage_metadata.sql), [`DATABASE.md`](DATABASE.md) | A second migration rejects blank and bidirectional-control filenames, compares opaque keys exactly, and blocks blank MIME values and header line breaks. Keeping V1 intact lets an existing V1 database upgrade through Flyway's normal history. A failed V2 validation leaves existing rows in place for deliberate correction. |
| [`DatabaseFoundationIT.java`](../backend/src/test/java/com/homecloud/database/DatabaseFoundationIT.java), [`POSTGRESQL.md`](POSTGRESQL.md) | Expanded checks cover the connection pool, database defaults, mapped values, activity history after file deletion, and migration behavior with existing V1 rows. The setup guide explains why each full test run uses fresh disposable data. |
| [Storage ADR](adr/0001-storage-consistency.md) | Describes cleanup if an upload loses a race after moving its bytes, quota reservation when file length is unknown, and what callers see when they retry a name or open a download during deletion. These are rules for the future storage implementation. |

**Design trade-off.** An activity index ending in `created_at` can supply part of the requested order, while ties may still need sorting on `id`. The review used a forced index plan, so the result establishes how the index orders rows. The activity feature should measure the actual query before adding index columns that also increase write and storage costs. The same idea applies to the concurrency test: a root-name race proves the database constraint, and the folder and file features still need tests for their own transaction boundaries.

**What was verified.** `./mvnw.cmd -B clean verify` passed 3 HTTP tests and 7 integration tests on disposable PostgreSQL 18.6. The integration tests verified a real Flyway V1-to-V2 upgrade. An invalid V1 row blocked the upgrade. After the test fixture was corrected, V2 applied and preserved the row's ID, owner, and storage key. A separate run against an already migrated test target stopped before Spring Boot started.

**Try tracing the failure.** A file has moved from temporary storage to its final key. The final transaction then finds that another request already claimed the name. Walk through which rows and disk paths a retry needs to check, and explain why it must know whether the metadata commit succeeded before deleting bytes.

### Documentation update — Add the engineering notebook

This file records the system flow, file responsibilities, design trade-offs, and change history. [`AGENTS.md`](../AGENTS.md) asks contributors to update it as part of future work. [`README.md`](../README.md) links to it from the repository entry point. This change is documentation only.

### 3. Add session authentication and registration

**What changed.** The backend can create regular accounts, log users in and out, and return the current user. It can also provision the first administrator during startup. The browser can exercise these endpoints through the Vite proxy while the frontend login screens are still planned. [Roadmap item 3](ROADMAP.md)

```mermaid
sequenceDiagram
    participant Browser
    participant Security as Spring Security
    participant Auth as Auth controller and service
    participant DB as PostgreSQL
    Browser->>Security: GET /auth/csrf
    Security-->>Browser: Session cookie and token information
    Browser->>Security: POST /auth/login with cookie and CSRF header
    Security->>Auth: Validated HTTP request
    Auth->>DB: Look up canonical username
    Auth-->>Browser: Rotated session cookie and public account
    Browser->>Security: GET /auth/me with new cookie
    Security->>DB: Check account is still active by ID
    Security-->>Browser: Current public account or 401
```

CSRF protection checks that a request carrying the browser's session cookie also carries the expected token. Authentication then checks the password against the stored BCrypt value. A successful login rotates the session ID and saves the authenticated security context. A fresh token is needed after login. On later requests, the session identifies an account by UUID and a database check confirms the account is still active. This gives deactivation an effect on the next request even when a browser still has a cookie. [Spring Security session management](https://docs.spring.io/spring-security/reference/servlet/authentication/session-management.html)

| Files | What changed and why |
| --- | --- |
| [`AuthConfiguration.java`](../backend/src/main/java/com/homecloud/auth/AuthConfiguration.java), [`AuthController.java`](../backend/src/main/java/com/homecloud/auth/AuthController.java) | Configure the security filters, session, CSRF, and initial admin setup. The controller defines the JSON boundary and explicitly saves the authenticated context on login. |
| [`AccountService.java`](../backend/src/main/java/com/homecloud/auth/AccountService.java), [`AccountInput.java`](../backend/src/main/java/com/homecloud/auth/AccountInput.java), [`AccountPrincipal.java`](../backend/src/main/java/com/homecloud/auth/AccountPrincipal.java) | Normalize input, check passwords, and create the user and quota in one transaction. The session principal carries the user's identity and role and leaves the stored password hash in the backend. |
| [`AuthRateLimit.java`](../backend/src/main/java/com/homecloud/auth/AuthRateLimit.java), [`AuthResponses.java`](../backend/src/main/java/com/homecloud/auth/AuthResponses.java), [`AuthError.java`](../backend/src/main/java/com/homecloud/auth/AuthError.java) | Bound the work each peer and account can trigger and give callers predictable errors without exposing login failure details. |
| [`UserAccount.java`](../backend/src/main/java/com/homecloud/users/UserAccount.java), [`UserAccountRepository.java`](../backend/src/main/java/com/homecloud/users/UserAccountRepository.java), [`StorageQuotaRepository.java`](../backend/src/main/java/com/homecloud/storage/StorageQuotaRepository.java) | Give authentication the account and quota operations it needs. The database's existing unique constraints decide concurrent duplicate writes. |
| [`pom.xml`](../backend/pom.xml), [`application.properties`](../backend/src/main/resources/application.properties), [`application-local-dev.properties`](../backend/src/main/resources/application-local-dev.properties), [`.env.example`](../.env.example) | Add Spring Security and set secure cookie defaults. The explicit development profile allows a local browser session over loopback HTTP. |
| [`DatabaseFoundationIT.java`](../backend/src/test/java/com/homecloud/database/DatabaseFoundationIT.java), [`AuthRateLimitTest.java`](../backend/src/test/java/com/homecloud/auth/AuthRateLimitTest.java), [`HealthControllerTest.java`](../backend/src/test/java/com/homecloud/health/HealthControllerTest.java) | Exercise registration, session rotation, CSRF, deactivation, admin provisioning, and rate-limit behavior while retaining the health endpoint checks. |
| [`README.md`](../README.md), [`API.md`](API.md), [`DECISIONS.md`](DECISIONS.md), [`PROJECT_STATUS.md`](PROJECT_STATUS.md) | Explain setup, the auth endpoint contract, design decisions, and verification. |

**Design trade-off.** The limiter uses bounded process memory, which fits a single backend instance and resets on restart. A request from behind a proxy can share the proxy's peer bucket with other clients. If deployment later needs per-client addresses, define which proxies the server trusts before using forwarded headers.

**What was verified.** `./mvnw.cmd -B clean verify` passed 4 unit and MVC tests and 11 integration tests on disposable PostgreSQL. A separate real HTTP check confirmed that login rotates the cookie, the old cookie cannot access `/auth/me`, and logout requires a fresh CSRF token. This check uses a real servlet container because a mock request must be configured to represent a session cookie that the browser actually sent. [Verification details](PROJECT_STATUS.md)

**Try tracing a failure.** Imagine the quota insert fails just after the users insert. Follow both writes through `AccountService.java` and explain why a retry can start from a clean state. Then trace a request that uses a valid cookie after the account is deactivated and point to the check that rejects it.

### Authentication review follow-up

An anonymous browser needs a session to receive a CSRF token. In [`AuthController.java`](../backend/src/main/java/com/homecloud/auth/AuthController.java), the application now checks the peer's creation allowance before opening that session and gives it a short idle timeout. Successful login still rotates the session and restores the configured authenticated timeout. [`AuthConfiguration.java`](../backend/src/main/java/com/homecloud/auth/AuthConfiguration.java) rejects unsafe requests that have no session before Spring Security can materialize a token for them.

[`AuthRateLimit.java`](../backend/src/main/java/com/homecloud/auth/AuthRateLimit.java) gives each limiter its own bounded set of keys. One peer hitting the threshold for an account leaves the account accessible from other peers within its broader limit. [`AuthError.java`](../backend/src/main/java/com/homecloud/auth/AuthError.java) and [`AuthResponses.java`](../backend/src/main/java/com/homecloud/auth/AuthResponses.java) carry the retry delay to the HTTP client. The [API contract](API.md#authentication-and-sessions) describes the limits and token expiration.

[`AccountService.java`](../backend/src/main/java/com/homecloud/auth/AccountService.java) now computes BCrypt before opening the account transaction. The account and quota still commit together, and the initial administrator check still runs under its database lock. This keeps the database connection available to other work during the CPU-intensive password hash.

[`AuthRateLimitTest.java`](../backend/src/test/java/com/homecloud/auth/AuthRateLimitTest.java) covers capacity, expiry, concurrent use and the delay returned to a caller. [`DatabaseFoundationIT.java`](../backend/src/test/java/com/homecloud/database/DatabaseFoundationIT.java) checks HTTP `429`, CSRF session creation, restoration of the original timeout on login, and the existing registration and authentication flows. The final `./mvnw.cmd -B verify` run passed 6 unit and MVC tests and 12 integration tests on disposable PostgreSQL 18.6.

### 4. Add the folder API

An authenticated user can list, create, read, rename, move, and delete their folders. Each folder can also list its immediate contents in a shared page of file and folder metadata. Root has a null parent ID. [Issue #7](https://github.com/aislam5/HomeCloud/issues/7)

```mermaid
flowchart LR
    Session[Spring Security verifies the session] --> Controller[Folder controller reads the account ID]
    Controller --> Service[Folder service starts a write transaction]
    Service --> Lock[Repository locks the owner row]
    Lock --> Checks[Check ownership, names and ancestors]
    Checks --> Write[Apply and commit the change]
```

| Files | What changed and why |
| --- | --- |
| [`AuthConfiguration.java`](../backend/src/main/java/com/homecloud/auth/AuthConfiguration.java), [`AccountPrincipal.java`](../backend/src/main/java/com/homecloud/auth/AccountPrincipal.java) | The folder routes require an authenticated session. The principal supplies the account UUID and existing CSRF rules protect writes. |
| [`FolderController.java`](../backend/src/main/java/com/homecloud/folders/FolderController.java), [`FolderError.java`](../backend/src/main/java/com/homecloud/folders/FolderError.java), [`FolderResponses.java`](../backend/src/main/java/com/homecloud/folders/FolderResponses.java) | Parse UUIDs, validate the JSON shape, distinguish omitted PATCH fields from null, and translate errors into API responses. |
| [`FolderService.java`](../backend/src/main/java/com/homecloud/folders/FolderService.java) | Owns the folder rules and transaction boundaries. It acquires the owner lock before inspecting related rows and rejects nonempty deletion, name conflicts, and invalid parent chains. |
| [`FolderRepository.java`](../backend/src/main/java/com/homecloud/folders/FolderRepository.java) | Runs owner-scoped queries and combines public file and folder fields before sorting and pagination. The list count and rows share a database snapshot for each request. |
| [`DatabaseFoundationIT.java`](../backend/src/test/java/com/homecloud/database/DatabaseFoundationIT.java) | Exercises the secured API with PostgreSQL, including root moves, owner isolation, mixed entries, invalid names, and opposing moves. |
| [`API.md`](API.md), [`DATABASE.md`](DATABASE.md), [storage ADR](adr/0001-storage-consistency.md), [`PROJECT_STATUS.md`](PROJECT_STATUS.md) | Record API behavior, the lock protocol, and verification. |

**Why lock before reading.** If A and B start as siblings, one request can try to move A under B while another tries to move B under A. Each move looks valid against the original tree. The owner-row lock makes the second transaction wait before reading the tree. After the first commits, the second sees the changed hierarchy and rejects the cycle. Different owners can still write independently. The future file writers must use the same lock when claiming a name. [PostgreSQL transaction isolation](https://www.postgresql.org/docs/18/transaction-iso.html)

**What was verified.** `./mvnw.cmd -B clean verify` independently passed 6 unit and MVC tests and 15 integration tests on disposable PostgreSQL 18.6. [Verification details](PROJECT_STATUS.md)

**Try tracing a failure.** In an authenticated test session, create a parent and child. Try deleting the parent and check for `409`. PATCH the child with `{"parentId":null}`, then delete the now-empty parent and check for `204`. Follow each ownership and emptiness check through the service. [Folder API contract](API.md#folder-management)

### 5. Stream file uploads and downloads

An authenticated account can upload to its root or to one of its folders, then download the committed file as an attachment. The upload accepts the optional `folderId` before the `file` part so the server can validate ownership and reserve quota before writing the bytes. [Issue #9](https://github.com/aislam5/HomeCloud/issues/9)

| Files | What changed and why |
| --- | --- |
| [`AuthConfiguration.java`](../backend/src/main/java/com/homecloud/auth/AuthConfiguration.java), [`FileController.java`](../backend/src/main/java/com/homecloud/files/FileController.java), [`UploadRequest.java`](../backend/src/main/java/com/homecloud/files/UploadRequest.java) | Require an active session and a CSRF header for upload, parse the multipart stream with bounded headers, and stream authorized downloads as attachments. |
| [`FileResponse.java`](../backend/src/main/java/com/homecloud/files/FileResponse.java), [`FileError.java`](../backend/src/main/java/com/homecloud/files/FileError.java), [`FileResponses.java`](../backend/src/main/java/com/homecloud/files/FileResponses.java) | Return public file metadata and HTTP errors without exposing physical paths or storage keys. |
| [`FileService.java`](../backend/src/main/java/com/homecloud/files/FileService.java), [`FileRepository.java`](../backend/src/main/java/com/homecloud/files/FileRepository.java), [`V3__upload_reservations.sql`](../backend/src/main/resources/db/migration/V3__upload_reservations.sql) | Reserve quota before file I/O. Commit metadata, upload activity, and reservation release together after checking the destination again. |
| [`DirectoryName.java`](../backend/src/main/java/com/homecloud/folders/DirectoryName.java), [`FolderRepository.java`](../backend/src/main/java/com/homecloud/folders/FolderRepository.java), [`FolderService.java`](../backend/src/main/java/com/homecloud/folders/FolderService.java) | Share name validation, cross-type conflict checks, and the owner lock with the folder feature. |
| [`UploadStorage.java`](../backend/src/main/java/com/homecloud/storage/UploadStorage.java), [`LocalUploadStorage.java`](../backend/src/main/java/com/homecloud/storage/LocalUploadStorage.java), [`UploadRecovery.java`](../backend/src/main/java/com/homecloud/files/UploadRecovery.java) | Isolate filesystem operations, bound disk writes, promote by atomic rename, and retry incomplete uploads using the same lock as active writers. |
| [`pom.xml`](../backend/pom.xml), [`application.properties`](../backend/src/main/resources/application.properties), [`.env.example`](../.env.example), [`.gitignore`](../.gitignore) | Select the Jakarta-compatible Apache Commons streaming parser, disable container multipart spooling, configure byte limits and the private root, and include the provider tests in Git. |
| [`DatabaseFoundationIT.java`](../backend/src/test/java/com/homecloud/database/DatabaseFoundationIT.java), [`LocalUploadStorageTest.java`](../backend/src/test/java/com/homecloud/storage/LocalUploadStorageTest.java) | Exercise real HTTP transfers, access and order checks, quota and directory races, recovery, atomic promotion, and capacity rejection. |
| [`README.md`](../README.md), [`API.md`](API.md), [`ARCHITECTURE.md`](ARCHITECTURE.md), [`DATABASE.md`](DATABASE.md), [`DECISIONS.md`](DECISIONS.md), [`PROJECT_STATUS.md`](PROJECT_STATUS.md), [storage ADR](adr/0001-storage-consistency.md) | Document runtime configuration, the client contract, current transaction protocol, and verified behavior. |

**How the two transactions fit.** The owner lock makes quota and directory checks use current state. The first transaction commits the reservation and releases its database locks before the transfer. The filesystem lock stays held until metadata commits or cleanup finishes. If a folder claims the same name during the transfer, the second transaction rejects the upload. Cleanup verifies the reservation still exists before removing either disk object. A successfully committed file has already consumed its reservation, so a lost HTTP response does not trigger deletion.

**Why these boundaries.** Apache Commons FileUpload reads the multipart stream over Jakarta Servlet on Java 17. The request framing gives a conservative byte bound when available. Permanent lock files let recovery and live uploads coordinate after a restart with bounded lock-file growth. A process crash can leave recoverable work. Host power-loss durability has not been verified. [Apache Commons streaming API](https://commons.apache.org/proper/commons-fileupload/streaming.html)

**What was verified.** On Windows, `./mvnw.cmd -B clean verify` passed 9 unit and MVC tests and 21 integration tests against disposable PostgreSQL 18.6. Real Tomcat tests checked byte-for-byte downloads and directory name conflicts that arose during a transfer. Recovery tests seeded interrupted stages and exercised cleanup retries, and the provider rejected writes below the configured disk reserve. The frontend's 14 tests and production build also passed. [Verification details](PROJECT_STATUS.md)

**Try tracing a failure.** Start an upload to a test folder, then create a folder with the same name while the transfer is still running. The upload should return `409 NAME_TAKEN`. Follow the reservation and both possible disk objects through cleanup. [File API contract](API.md#file-uploads-and-downloads)

## Updating this notebook

### 10. Private Windows deployment preparation

[Issue #19](https://github.com/aislam5/HomeCloud/issues/19) prepares an immutable application release for the production Windows desktop. The development laptop and its running services remain separate. Production requires its own PostgreSQL database, role, password, and explicit private storage outside Git. Actual desktop provisioning, cold reboot and Tailscale acceptance have not run.

| Files | Purpose |
| --- | --- |
| `scripts/Build-Deployment.ps1` | Builds/tests the frontend and backend, stages public assets only in Maven's generated output, and creates `homecloud.jar`, `SHA256SUMS` and `release.json` with source commit, dirty status, build time and artifact hash. |
| `AuthConfiguration.java`, `application-production.properties` | Permit public GET/HEAD for the packaged page/assets, while preserving API authentication and CSRF; select loopback, Secure cookies and packaged-only static resources in production. |
| `config/ProductionConfiguration.java`, `ProductionConfigurationTest.java` | Validate resolved production settings before datasource singleton creation, preventing unsafe database/storage/profile settings from reaching Flyway. Tests cover accepted settings, unsafe overrides, development profile/Git storage rejection and early validation ordering. |
| `scripts/deployment/Start-HomeCloud.ps1`, `Register-HomeCloudTask.ps1` | Validate private runtime configuration and the selected release, restrict the Java environment, prevent duplicate supervisors, retry application exits, and register an explicit password-logon boot task under a dedicated limited account. |
| `scripts/deployment/Test-DeploymentLauncher.ps1`, `scripts/Test-Deployment.ps1` | Exercise isolated launcher validation and real packaged UI/API operation, authentication/CSRF, Secure cookies, upload/restart persistence, and a stopped database/storage backup restored into fresh destinations. |
| `.github/workflows/verify.yml` | Add production artifact building and isolated launcher validation to the existing Windows CI job. |
| `README.md`, `ARCHITECTURE.md`, `DECISIONS.md`, `DEPLOYMENT.md`, `TESTING.md`, `PROJECT_STATUS.md`, this notebook | Explain the production boundary, operating procedures, verification and remaining desktop acceptance checks. |

The build produces one JAR serving the React page/assets and API from the same origin. On the desktop, the operator creates an external release tree, protected runtime configuration, and a separate service-owned storage directory. The startup task invokes the supervisor without interactive login. Only explicit settings reach Java, which validates the production boundary before initializing PostgreSQL. Tailscale Serve terminates private HTTPS and proxies to loopback. An unused dedicated HTTPS port preserves existing Ollama mappings; setup never resets shared Tailscale configuration.

Updates stop the supervisor and verify its specific Java child and database writers are gone before selecting another immutable release. A backup captures PostgreSQL and the complete matching storage tree while the application is stopped. Restoration uses fresh destinations and the matching release. A schema-changing rollback requires a compatible binary or a matched database/storage restore, since replacing the JAR cannot reverse Flyway migrations. Forced task termination can leave a child process; the documented maintenance checks remain mandatory.

Verification passed using Windows PowerShell 5.1. `scripts/Build-Deployment.ps1 -OutputDirectory <fresh-temp-release>` ran in a separate build worktree and passed 40 frontend tests/build, 16 backend tests and packaging; the final manifest recorded dirty source and matched the JAR checksum. `scripts/Test-Deployment.ps1 -ReleaseDirectory <temp-release>` passed packaged UI/JS MIME checks, API denial, CSRF, Secure/HttpOnly cookies, upload/restart byte persistence and an offline database/storage backup restored into fresh destinations with matching download bytes. `scripts/deployment/Test-DeploymentLauncher.ps1` passed ten checks, including expected error messages for invalid settings, corrupted bytes, traversal, inherited/broad configuration ACLs and storage junctions. `scripts/Test-Release.ps1 -SkipBrowserInstall` passed 16 unit/MVC, 35 integration, 40 frontend and six desktop/mobile browser tests. The test clusters and listeners stopped, and existing development services stayed available. Independent review prompted explicit source provenance and stronger rejection assertions; `git diff --check` passed.

Desktop reboot without login, dedicated account permissions, real Tailscale HTTPS and unchanged Ollama access remain host acceptance checks. For manual acceptance, follow `DEPLOYMENT.md` on the production desktop, record a cold boot without user login, sign in over private HTTPS from the laptop, upload/restart/download and compare bytes, then perform an isolated restore drill while checking Ollama's original route.

### Release script argument-forwarding review follow-up

Copilot's comment on [PR #18](https://github.com/aislam5/HomeCloud/pull/18#discussion_r5075587298) identified a missing npm argument separator. `scripts/Test-Release.ps1` now invokes `npm exec -- playwright install chromium`, matching CI and explicitly forwarding the browser installation arguments to Playwright. Previously, the command omitted `--`, leaving npm to interpret those arguments. No application behavior or security boundaries change. `PROJECT_STATUS.md` records the verification.

The default `.\scripts\Test-Release.ps1` run exercised browser installation without `-SkipBrowserInstall`. Its generated reports show 12 backend unit/MVC tests, 35 integration tests, and all six desktop/mobile Chromium scenarios passing; the frontend's 40 tests and production build also completed before E2E. The disposable PostgreSQL log confirms shutdown after the suite. Independent review found no blockers, and `git diff --check` passed. For a manual check, run the default script and confirm Chromium installation precedes the browser tests.

### 9. Release quality and CI

The release workflow builds and tests the application on Linux and Windows. Real browser scenarios exercise the same API and UI used during manual review, using generated accounts and files. The local PowerShell script provisions separate backend and browser databases and stops its disposable cluster after verification. [Issue #17](https://github.com/aislam5/HomeCloud/issues/17)

| Files | Purpose |
| --- | --- |
| `.github/workflows/verify.yml` | Run Linux PostgreSQL 18 integration and browser checks, plus Windows unit/build checks. Pin official actions, use a read-only repository token, and retain failure diagnostics for seven days. |
| `frontend/playwright.config.ts`, `e2e/homecloud.spec.ts` | Define serial desktop/mobile Chromium projects and real authentication, file lifecycle, download, access denial, and administrator scenarios. Capture screenshots and failure traces. |
| `frontend/e2e/start-backend.mjs` | Validate the dedicated database's name, role, ownership, permissions, and freshness before launching the packaged API with private temporary storage. Restrict inherited environment variables so host Spring/JVM settings cannot redirect migrations. |
| `scripts/Test-Release.ps1` | Generate disposable credentials and a loopback cluster, build/verify in order, restore environment variables, and stop the owned database even after test failure or startup timeout. |
| `frontend/package.json`, `package-lock.json`, `tsconfig.e2e.json`, `vite.config.ts`, `.gitignore` | Pin Playwright, separate component and browser test discovery, type-check browser specs, isolate Vite caches, and exclude generated reports and logs from Git. |
| `README.md`, `TESTING.md`, `ARCHITECTURE.md`, `DECISIONS.md`, `PROJECT_STATUS.md`, this notebook | Explain local/CI entry points, test isolation, diagnostics, compatibility choices, and verification evidence. |

The Linux job first provisions two fresh databases under non-superuser roles. Backend verification applies migrations to its integration database and packages the JAR. Playwright starts a second API and frontend on ports `18080` and `15173`, using the E2E database. A preflight checks the connection before Spring starts. Only platform variables and explicit fixture settings reach Java. Deliberately conflicting parent connection settings confirm that boundary. Browser tests keep session cookies in separate contexts and use real CSRF headers and file bytes.

The local script uses an available PostgreSQL port and leaves the usual review ports alone. Vite's second-instance option and separate cache let both frontends coexist. CI installs clean dependencies with `npm ci`. The local command reuses installed dependencies after checking their declared versions, so it does not replace files underneath a running review frontend.

The complete Windows run passed 12 backend unit/MVC tests, 35 integration tests, 40 frontend tests, the frontend build, and six Chromium E2E scenarios. Desktop/mobile screenshots were inspected, including long folder names. Independent review found the inherited-configuration isolation gap and the final launcher restricts that environment. Hosted workflow results are recorded after publication. For manual verification, follow `docs/TESTING.md` and open the Playwright report after the local run.

The first hosted Linux job passed. The Windows job exposed a fixture assumption because an elevated runner can assign temporary directories and files to the Administrators group. `LocalUploadStorageTest.java` now provisions its dedicated temporary root under the service account, as required by the provider, and checks ACL grants against that account. This keeps production ownership checks enabled while testing the same private-storage contract on hosted Windows.

The corrected revision passed both hosted jobs, including the Linux PostgreSQL/browser suite and Windows unit/build checks. The fixture correction also passed `./mvnw.cmd -B clean test` locally with all 12 unit/MVC tests. [Hosted verification run](https://github.com/aislam5/HomeCloud/actions/runs/52323686116) · [PR #18](https://github.com/aislam5/HomeCloud/pull/18)

### 8. Frontend feature UI

The browser now exposes the merged backend features through responsive React screens. Users can register and sign in, browse root and nested folders, upload and download files, rename and move resources, confirm permanent deletion, view usage and activity, and sign out. Administrators see People for account status and quota assignment. [Issue #15](https://github.com/aislam5/HomeCloud/issues/15)

| Files | Purpose |
| --- | --- |
| `frontend/src/App.tsx`, `styles.css` | Restore the session, select hash-based views, gate administrator navigation, display usage, and lay out the responsive workspace. The skip link focuses content without changing routes. |
| `frontend/src/api/client.ts`, `types.ts`, `format.ts` | Define typed public DTOs, cookie/CSRF requests, session generation guards, cancellation and error handling, and shared display formatting. Historical activity details stay unused by the UI. |
| `frontend/src/auth/AuthForm.tsx` | Validate registration/sign-in inputs, show server errors, clear credentials after success, and reset the pre-login CSRF token after the backend rotates the session. |
| `frontend/src/files/FileBrowser.tsx` | Load separate paginated file/folder lists, navigate breadcrumbs, choose move destinations, confirm deletion, and upload sequentially with the destination part first. Native download links preserve streaming. |
| `frontend/src/dashboard/Dashboard.tsx`, `activity/ActivityView.tsx`, `admin/AdminView.tsx` | Show usage and counts, paginate public activity, and manage account status and quotas with confirmation. Successful admin changes refresh sidebar usage. The quota form uses exact JavaScript-safe integers, with its supported maximum shown to the user. |
| `frontend/src/App.test.tsx`, `api/client.test.ts`, and feature component test files | Exercise session restoration/expiry, CSRF and multipart handling, canceled/stale responses, invalid successful JSON, UI actions, and loading/error/retry states. |
| `frontend/package.json`, `package-lock.json`, `tsconfig.json` | Pin compatible DOM/component test dependencies and include the standard iterable DOM types used by form-data tests. |
| `README.md`, `API.md`, `ARCHITECTURE.md`, `DECISIONS.md`, `PROJECT_STATUS.md`, this notebook | Explain the screens, client security boundaries, dependency choices, local usage, and verification. |

On startup, the app reads `/auth/me`. An anonymous browser sees sign-in. Before a write, the client fetches and caches the CSRF token and sends its header with the HttpOnly session cookie. Login clears the old cached token. A protected `401`, or a `403` whose follow-up account check confirms expiry, clears the private views. A session generation prevents a late response from an older session affecting a new login. Uploads can be canceled and use the provider's server-side recovery rules when a transfer outcome is uncertain.

The implementation keeps the current backend API and React stack. Native dialogs handle modal focus, while native download links keep large file bytes outside JavaScript memory. All private data uses same-origin requests, and credentials are never written to local or session storage.

`npm.cmd test` passed 40 tests and `npm.cmd run build` passed. A live check of the actual API client against isolated local PostgreSQL and storage verified session/CSRF rotation, file bytes, mutations, dashboard/activity, administrator quota rejection, deletion, and logout. Independent review found and resolved session response races and UI consistency issues. Browser and native automation hosts were unavailable, so rendered desktop/mobile inspection remains pending.

For manual review, run both servers, register and sign in, create a folder, upload a small file, compare its downloaded bytes, rename/move/delete it, and inspect Overview and Activity. Sign in as a provisioned administrator to change another account's quota and activation. Check the same screens on a narrow viewport and navigate dialogs with the keyboard.

### 7. Dashboard, activity, and quota administration

The API now returns the account's usage, visible file count, folder count, and recent activity. Administrators can list public account fields, activate or deactivate another account, and set a quota. This branch builds on the file lifecycle work in PR #12. [Issue #13](https://github.com/aislam5/HomeCloud/issues/13)

| Files | Purpose |
| --- | --- |
| `dashboard/DashboardController.java`, `DashboardService.java`, `DashboardRepository.java` | Return owner-scoped usage and a consistent dashboard snapshot. Pending deleted files disappear from visible counts while their bytes remain charged. |
| `activity/ActivityController.java`, `ActivityService.java`, `ActivityRepository.java`, `ActivityResponses.java` | Return bounded pages ordered by descending timestamp and UUID. Queries select public fields and omit historical JSON details. Recent activity is limited to ten entries. |
| `users/AdminController.java`, `AdminService.java`, `AdminRepository.java`, `AdminResponses.java`, `AdminError.java` | Validate exact request fields, enforce ADMIN in the service and HTTP layer, and manage activation and quota changes with audit activity. |
| `AuthConfiguration.java`, `folders/FolderService.java`, `FolderRepository.java` | Authorize the new routes and append folder activity in each successful write transaction. |
| `DatabaseFoundationIT.java` | Verify totals, isolation, sanitized activity, administrator role and CSRF checks, invalid input, deactivation, reservations, concurrent quota admission, and opposing administrator writes. The first-administrator bootstrap test runs before administrator fixtures exist. |
| `README.md`, `API.md`, `ARCHITECTURE.md`, `DATABASE.md`, `DECISIONS.md`, storage ADR, `PROJECT_STATUS.md`, this notebook | Document current endpoints, public fields, lock ordering, operational behavior, and verification. |

A dashboard request uses a repeatable-read snapshot so its counts, usage, and activity agree. The activity query scopes every row to the signed-in account and never selects stored JSON details. Folder and file writes append activity in the transaction that changes the resource. Administrative changes append activity to the acting administrator's history, with the target account identified by UUID.

Quota updates lock the actor and target account rows in UUID order, verify the actor remains an active administrator, then lock the target quota. The numeric comparison includes committed files and durable upload reservations. Pending deletion retains its file row, so a quota decrease cannot release those bytes early. This preserves the owner-before-quota order used by uploads while avoiding deadlocks between administrators updating each other through audit foreign keys.

Administrators receive `409 SELF_DEACTIVATION` when attempting to deactivate themselves. Opposing administrator requests serialize and recheck permission, preserving an active account that can manage the others. Null bodies, unknown fields, negative limits, fractions, and out-of-range integers receive `400`. The chosen activity response currently uses empty details for every event, which gives a stable public shape without exposing historical internal JSON.

For a manual check, provision an administrator, register a second account, upload a small file, and read its dashboard and activity. As administrator, set that user's quota above usage, attempt a limit below usage, then deactivate the account and confirm its next authenticated request is rejected.

Verification used `./mvnw.cmd -B clean verify` against disposable PostgreSQL 18.6 on Windows. All 12 unit/MVC and 35 integration tests passed. Independent review identified the cross-administrator audit lock ordering and self-deactivation issues, which the final locking protocol and regression tests address. An `EXPLAIN (ANALYZE, BUFFERS)` check over 20,000 temporary history entries with timestamp ties used a backward scan of the existing owner/timestamp index and incremental sorting. Its first 20 rows completed in 0.057 ms locally, so this change retains the existing index. [Verification details](PROJECT_STATUS.md)

### 6. File metadata and lifecycle

The API now supports paginated file lists, metadata lookup, rename, move, and permanent deletion. Metadata operations reuse the owner lock and exact directory naming rules. A rename or move updates metadata while preserving the opaque storage key and bytes. Empty patches and invalid fields receive `400`, foreign resources receive `404`, and conflicting directory names receive `409`. [Issue #11](https://github.com/aislam5/HomeCloud/issues/11)

| Files | Purpose |
| --- | --- |
| `FileMetadataController.java`, `FileMetadataService.java`, `FileMetadataRepository.java` | Parse metadata requests, distinguish an omitted folder from explicit root, return a consistent paginated snapshot, and perform owner-locked writes with activity. |
| `DeleteRepository.java`, `DeleteService.java`, `DeleteRecovery.java`, `V4__file_deletion_intents.sql` | Persist owner-consistent deletion intents, coordinate physical removal through a filesystem lease, and retry failed work without releasing names or quota early. |
| `FileController.java`, `AuthConfiguration.java`, `FileResponses.java` | Expose DELETE and the metadata routes with session and CSRF protection and shared JSON errors. |
| `FileRepository.java`, `FileService.java`, `FolderRepository.java` | Hide pending files from downloads and folder contents. Recheck metadata after a failed open so a concurrent deletion can return `404`. Existing name and quota queries continue counting pending files. |
| `DatabaseFoundationIT.java` | Verify lifecycle behavior, access denial, validation, concurrent name claims, busy storage leases, missing objects, failed removal and recovery, and the owner-consistency database constraint. Each fixture account uses an independent test peer to avoid sharing authentication limits. |
| `API.md`, `DATABASE.md`, `ARCHITECTURE.md`, `DECISIONS.md`, storage ADR, `PROJECT_STATUS.md`, this notebook | Record the implemented endpoints, durable deletion flow, and verification. |

The DELETE request first commits intent under the owner lock. New reads immediately hide that file, while its database row reserves the name and quota. Outside the transaction, deletion acquires the storage lease and confirms the durable intent before removing bytes. A short final transaction removes metadata and records activity together. A failed disk operation returns `503 DELETE_PENDING` and recovery retries after a minute. Repeating physical cleanup is safe when an earlier attempt removed the bytes before the process stopped.

This follows the existing storage ADR. The owner lock prevents metadata changes while intent is recorded. The filesystem lease coordinates concurrent delete requests and recovery. The composite foreign key prevents an intent from naming someone else's file even through direct SQL. Recovery targets process interruption. Host power-loss durability remains unverified.

For a manual check, upload a file into a test folder, rename it, move it to root with `folderId: null`, and confirm the download bytes match. Delete it and check that metadata and download return `404` and its name can be reused.

Verification on Windows used `./mvnw.cmd -B clean verify` against fresh disposable PostgreSQL 18.6. All 10 unit/MVC and 28 integration tests passed. Native open-reader deletion was exercised and completed or recovered according to Windows sharing rules. Independent review found an owner-consistency gap in the draft migration, which the composite foreign key and regression test address.

### File metadata null-body review follow-up

`FileMetadataController.java` explicitly rejects a null PATCH body before accessing its fields. This closes the null dereference identified by Copilot in PR #12 and returns the existing `400 INVALID_REQUEST` response. `FileMetadataControllerTest.java` checks the direct null-body guard and the HTTP boundary with JSON null, a missing body, an array, a scalar, and an empty object. Invalid requests never call the metadata service. `./mvnw.cmd -B test` passed all 12 unit/MVC tests on Windows. `PROJECT_STATUS.md` records this verification. [PR #12](https://github.com/aislam5/HomeCloud/pull/12)

### File storage permission review follow-up

Copilot identified that inherited filesystem permissions could expose upload bytes to other local accounts. `LocalUploadStorage.java` now restricts the storage directory to its owner before acquiring upload locks or staging bytes. POSIX systems use directory mode `0700` and create staged files atomically with mode `0600`. Windows replaces the directory ACL with an inheritable owner-only grant and creates upload files with an explicit owner-only ACL. Atomic promotion preserves the file's permissions. A filesystem without either permission model rejects uploads. The configured root must be a dedicated directory owned by the service account because the provider tightens its existing permissions. [PR #10](https://github.com/aislam5/HomeCloud/pull/10)

`LocalUploadStorageTest.java` checks the root and both staged and final object permissions using the host platform's permission API. `README.md` explains the directory ownership requirement, and `PROJECT_STATUS.md` records verification. On Windows, `./mvnw.cmd -B clean test` passed all 10 tests. POSIX assertions are included but have not run on this Windows host.

For each project change, add a short entry and update earlier diagrams or explanations when the current flow changes. Record the issue or PR when available. Keep historical entries in place and mark any old behavior that a newer entry replaces.

1. **What changed.** Describe the user-visible or operational effect and link the files that implement, configure, test, or document it. Group related files and explain their role and what changed in them.
2. **How it works.** Trace one relevant request, startup sequence, or background operation. Name the source of truth and the point where any data is written or validated.
3. **Why we chose it.** Record the constraint or trade-off that drove the choice. If a rule spans users, services, storage, or two concurrent requests, explain who enforces it and what failure it prevents.
4. **What we checked.** Record the checks that ran, the expected behavior, and any remaining gap. Label planned behavior and open design decisions so a reader can tell what the current code does.
