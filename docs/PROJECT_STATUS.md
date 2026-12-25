# Project status

## MVP progress

| Roadmap item | GitHub | Status |
| --- | --- | --- |
| 1. Bootstrap | [Issue #1](https://github.com/aislam5/HomeCloud/issues/1), [PR #2](https://github.com/aislam5/HomeCloud/pull/2) | Merged |
| 2. Database foundation | [Issue #3](https://github.com/aislam5/HomeCloud/issues/3), [PR #4](https://github.com/aislam5/HomeCloud/pull/4) | Implementation and independent verification complete. |
| 3. Authentication and security | [Roadmap](ROADMAP.md) | Next milestone. |

## Database foundation verification

- `backend` — `./mvnw.cmd -B clean verify` passed 3 HTTP tests and 7 integration tests against fresh, disposable PostgreSQL 18.6. Flyway applied V1 and V2, Hibernate validated the schema on restart, and the suite exercised an upgrade from V1. A separate run confirmed that a reused test database is rejected before Spring Boot starts.
- `frontend` — `npm.cmd test` passed all 14 tests. `npm.cmd run build` succeeded.
- Windows smoke test — `GET /api/v1/health` returned HTTP 200 with `{"status":"UP"}` directly and through the Vite proxy against an isolated database.

See the [native PostgreSQL setup](POSTGRESQL.md) for development provisioning and the [proposed storage ADR](adr/0001-storage-consistency.md) for the transaction rules that later folder and file work must implement and verify.
