# Project status

## MVP progress

| Roadmap item | GitHub | Status |
| --- | --- | --- |
| 1. Bootstrap | [Issue #1](https://github.com/aislam5/HomeCloud/issues/1), [PR #2](https://github.com/aislam5/HomeCloud/pull/2) | Merged |
| 2. Database foundation | [Issue #3](https://github.com/aislam5/HomeCloud/issues/3), [PR #4](https://github.com/aislam5/HomeCloud/pull/4) | Merged. |
| 3. Authentication and security | [Issue #5](https://github.com/aislam5/HomeCloud/issues/5), [PR #6](https://github.com/aislam5/HomeCloud/pull/6) | Merged. |
| 4. Folder management | [Issue #7](https://github.com/aislam5/HomeCloud/issues/7), [PR #8](https://github.com/aislam5/HomeCloud/pull/8) | Merged. |
| 5. File storage, upload, and download | [Issue #9](https://github.com/aislam5/HomeCloud/issues/9), [PR #10](https://github.com/aislam5/HomeCloud/pull/10) | Merged. |
| 6. File metadata and lifecycle | [Issue #11](https://github.com/aislam5/HomeCloud/issues/11), [PR #12](https://github.com/aislam5/HomeCloud/pull/12) | Merged. |
| 7. Dashboard, activity, and quota administration | [Issue #13](https://github.com/aislam5/HomeCloud/issues/13), [PR #14](https://github.com/aislam5/HomeCloud/pull/14) | Merged. |
| 8. Frontend feature UI | [Issue #15](https://github.com/aislam5/HomeCloud/issues/15), [PR #16](https://github.com/aislam5/HomeCloud/pull/16) | Merged. Desktop/mobile browser checks are now covered by release verification. |
| 9. Release quality and CI | [Issue #17](https://github.com/aislam5/HomeCloud/issues/17), [PR #18](https://github.com/aislam5/HomeCloud/pull/18) | Merged. Local and hosted Linux/Windows verification passed. |
| 10. Private Windows deployment | [Issue #19](https://github.com/aislam5/HomeCloud/issues/19) | Implementation and isolated verification passed. Production desktop provisioning, cold reboot, private HTTPS and Ollama checks remain outstanding. |

## Private Windows deployment verification

### PR #20 inline review follow-up

[PR #20](https://github.com/aislam5/HomeCloud/pull/20) follow-up fixes production-profile junction/validation gaps, launcher reparse and configuration-directory permission checks, privileged task-account rejection and argument quoting, bounded JVM/supervisor diagnostics, release JAR discovery/JSON encoding, and deployment-test parity. The optional asset-cache/favicon behavior remains unchanged by an explicit documented choice.

Verification ran in isolated feature worktrees on Windows PowerShell 5.1. From the corresponding worktree root (with `$release` set to the fresh temporary release directory), commands and results were:

| Command | Result |
| --- | --- |
| `powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\Build-Deployment.ps1 -OutputDirectory $release` | Passed 40 frontend tests/build, 17 backend tests (including all five production-configuration tests and the actual Windows junction test), and JAR packaging. Release JSON was BOM-free and its hash matched the JAR and checksum manifest. Dirty source was recorded. |
| `powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\Test-Deployment.ps1 -ReleaseDirectory $release` | Passed packaged UI/JS MIME, anonymous `401` and authenticated `403` private-file denial, session/CSRF and Secure/HttpOnly/SameSite=Lax cookies, upload/restart byte matching, and backup/restore byte matching with the documented restore flags. The owned PostgreSQL server stopped and the fixture was removed. |
| `powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\deployment\Test-DeploymentLauncher.ps1` | Passed existing rejection cases plus configuration-parent ACL, configuration/current-selection junctions, supervisor lock contention, log rotation, transient log-lock recovery and both child output streams. Fixture cleanup passed. |
| `powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\deployment\Test-TaskRegistration.ps1` | Passed mocked service/admin/nonlocal-account denial, local Administrators membership, normalized task identity and trailing-backslash quoting. No real task or account was changed. |
| `git -c core.safecrlf=false diff --check` | Passed. |

The initial deployment run exposed an incorrect anonymous `403` test expectation; the final assertions follow the existing authentication contract and also check signed-in denial. Independent review of the final combined changes found no blockers. The PowerShell execution-policy override applied only to test child processes on this build host; production task policy remains unchanged. The full release/browser suite and hosted CI were not rerun for this follow-up. Actual desktop task registration, cold boot, private HTTPS and Ollama acceptance remain pending; no commit, push or deployment was performed.

Suggested manual check: under the dedicated desktop service account run the installed launcher with `-ValidateOnly`, then follow the existing cold-boot/private-HTTPS acceptance procedure and inspect the bounded JVM startup logs if startup fails.

### Original deployment preparation

- `scripts/Build-Deployment.ps1 -OutputDirectory <fresh-temp-release>` passed in a separate build worktree with 40 frontend tests/build, 16 backend tests and packaged frontend assets. `release.json`, `SHA256SUMS` and the JAR hash matched; uncommitted source was explicitly recorded.
- `scripts/Test-Deployment.ps1 -ReleaseDirectory <temp-release>` passed packaged HTML/JS and MIME checks, API denial, CSRF, Secure/HttpOnly cookies, registration/login, upload/restart byte persistence, and a stopped PostgreSQL/storage backup restored into a fresh database/storage pair with matching download bytes.
- `scripts/deployment/Test-DeploymentLauncher.ps1` passed ten isolated controls/rejection checks covering production identity, storage separation, injected settings, checksums, release traversal, protected configuration ACLs and storage junctions. No tasks or production configuration were changed.
- `scripts/Test-Release.ps1 -SkipBrowserInstall` passed 16 backend unit/MVC tests, 35 integration tests, 40 frontend tests/build and six desktop/mobile browser scenarios. Disposable clusters and test listeners stopped; manual development services remained available.
- Independent implementation and integration testing used separate worktrees. Code review identified and corrected ambiguous rejection assertions and missing dirty-source provenance. Real task identity, automatic cold-boot recovery, Tailscale HTTPS and preserved Ollama routes require the separate [desktop acceptance record](DEPLOYMENT.md#acceptance-record-still-required-on-the-desktop).

## Release quality verification

- PR #18 review follow-up adds the explicit `--` separator to the local Playwright installation command. The default `.\scripts\Test-Release.ps1` run, including browser installation, completed backend verification (12 unit/MVC and 35 integration tests), 40 frontend tests, the production build, and six desktop/mobile E2E tests. Independent review found no blockers.
- `.\scripts\Test-Release.ps1 -SkipBrowserInstall` passed on Windows with fresh disposable PostgreSQL 18.6. Results were 12 backend unit/MVC tests, 35 backend integration tests, 40 frontend tests, a successful frontend build, and six real desktop/mobile Chromium E2E tests.
- Desktop and mobile file-browser screenshots were inspected. The suite verified long-name wrapping without horizontal page overflow, keyboard skip-link focus, byte-matching downloads, CSRF and owner denial, and administrator activation/quota behavior.
- Independent review addressed inherited Spring/JVM configuration, database ownership/freshness checks, startup cleanup, and npm argument forwarding. The manual review app remained reachable on its original ports while test servers stopped.
- Hosted Linux integration/browser and Windows build/unit jobs passed after the storage fixtures explicitly established service-account ownership on elevated Windows. [Hosted verification run](https://github.com/aislam5/HomeCloud/actions/runs/52323686116)

## Frontend feature verification

- `frontend` — `npm.cmd test` passed 40 tests. `npm.cmd run build` passed TypeScript checking and Vite bundling. Component tests cover authentication, file actions, multipart ordering, destructive confirmation, dashboard/activity/admin states, and session boundary regressions.
- Live client smoke — the actual frontend API client passed session/CSRF, folder creation, upload/download byte matching, rename/root move, dashboard/activity reads, administrator quota conflict, deletion, and logout checks against disposable local services.
- Independent review addressed stale session responses, expired logout, malformed successful JSON, focus navigation, supported Unicode filename lengths, and sidebar quota refresh. Interactive browser automation was unavailable at that milestone. The release checks above now exercise desktop/mobile Chromium and provide inspected screenshots.

## Dashboard and administration verification

- `backend` — `./mvnw.cmd -B clean verify` passed 12 unit/MVC tests and 35 integration tests on disposable PostgreSQL 18.6 and isolated Windows storage. Coverage includes owner isolation, sanitized activity, folder activity, administrator role and CSRF enforcement, deactivation, invalid request bodies, upload reservation accounting, and concurrent administrator/quota operations.
- `EXPLAIN (ANALYZE, BUFFERS)` on an isolated 20,000-entry activity history with timestamp ties used the existing owner/timestamp index backward plus incremental sort. The first 20 rows completed in 0.057 ms in this local check. The existing index was retained.
- Independent review and combined verification found no remaining blockers. The prerequisite file lifecycle work is merged in PR #12.

## Database foundation verification

- `backend` — `./mvnw.cmd -B clean verify` passed 3 HTTP tests and 7 integration tests against fresh, disposable PostgreSQL 18.6. Flyway applied V1 and V2, Hibernate validated the schema on restart, and the suite exercised an upgrade from V1. A separate run confirmed that a reused test database is rejected before Spring Boot starts.
- `frontend` — `npm.cmd test` passed all 14 tests. `npm.cmd run build` succeeded.
- Windows smoke test — `GET /api/v1/health` returned HTTP 200 with `{"status":"UP"}` directly and through the Vite proxy against an isolated database.

See the [native PostgreSQL setup](POSTGRESQL.md) for development provisioning and the [proposed storage ADR](adr/0001-storage-consistency.md) for the transaction rules that later folder and file work must implement and verify.

## Authentication verification

- `backend` — after the review follow-up, `./mvnw.cmd -B verify` passed 6 unit and MVC tests and 12 integration tests on fresh disposable PostgreSQL 18.6. The suite covers the authentication lifecycle, concurrent duplicate registration, deactivation, quota creation, first-admin provisioning, CSRF session allocation, and rate limiting.
- Windows HTTP smoke test — a local-dev session cookie was `HttpOnly` and `SameSite=Lax`. Login rotated the cookie and replaying the old cookie returned `401`. Logout rejected a stale CSRF token and returned `204` with a fresh one.
- `frontend` — `npm.cmd test` passed all 14 tests. `npm.cmd run build` succeeded.

## Folder management verification

- `backend` — `./mvnw.cmd -B clean verify` passed 6 unit and MVC tests and 15 integration tests on fresh, disposable PostgreSQL 18.6. Coverage includes owner isolation, CSRF, root moves, mixed contents, name conflicts, nonempty deletion, and opposing concurrent moves.

## File lifecycle verification

- Copilot review follow-up — `./mvnw.cmd -B test` passed 12 unit/MVC tests, including null and invalid PATCH request bodies. The controller rejects these before business logic runs.

- `backend` — `./mvnw.cmd -B clean verify` passed 10 unit and MVC tests and 28 integration tests on fresh disposable PostgreSQL 18.6 and Windows storage. The suite exercises metadata validation and owner isolation, root moves, concurrent name claims, intent ownership, pending visibility and name/quota retention, missing objects, failed deletion retries, and deletion with an open native reader.
- Independent review checked lock ordering and durable intent. Combined verification confirmed the integration coverage. Recovery tests seed durable interrupted states. Host power-loss behavior remains unverified.

## File storage verification

- Copilot review follow-up — `./mvnw.cmd -B clean test` passed 10 tests on Windows, including owner-only ACL checks for the root, staged uploads, and promoted objects. POSIX permission assertions require a POSIX host.

- `backend` — `./mvnw.cmd -B clean verify` passed 9 unit and MVC tests and 21 integration tests on fresh PostgreSQL 18.6 with isolated Windows storage. Tests cover binary transfer through Tomcat, multipart order, access denial, concurrent quota admission, root and nested directory races, active uploads during recovery, and cleanup retries.
- `frontend` — `npm.cmd test` passed all 14 tests and `npm.cmd run build` succeeded.
