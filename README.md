# HomeCloud

A self-hosted personal cloud and homelab management platform, starting with private file storage over a home network or Tailscale.

The bootstrap runs on native Windows and shows whether the frontend can reach the backend. Follow the [implementation roadmap](docs/ROADMAP.md) for subsequent features.

## Stack
The bootstrap uses React, TypeScript and Vite on the frontend, Java, Spring Boot and Maven on the backend, and JUnit and Vitest for tests.

The roadmap adds PostgreSQL, Spring Data JPA, Flyway, Spring Security, local filesystem storage and GitHub Actions.

## Run locally on Windows

Use PowerShell with JDK 17, Node.js 24 and npm 12. The first run needs access to Maven Central and the npm registry. The Maven Wrapper downloads Maven automatically.

Start the backend in one PowerShell window from the repository root.

```powershell
Set-Location backend
.\mvnw.cmd spring-boot:run
```

Start the frontend in a second PowerShell window from the repository root. Run `npm.cmd ci` after cloning or when dependencies change. For routine restarts, run `npm.cmd run dev` from `frontend\`.

```powershell
Set-Location frontend
npm.cmd ci
npm.cmd run dev
```

Open http://127.0.0.1:5173. The page should show **Backend reachable.** In a third window, check the direct API and the same API through the Vite proxy. Both should return JSON with status `UP`.

```powershell
Invoke-RestMethod http://127.0.0.1:8080/api/v1/health
Invoke-RestMethod http://127.0.0.1:5173/api/v1/health
```

Stop Spring Boot with Ctrl+C and reload the frontend. It should show **Backend unavailable.** Restart Spring Boot and reload to confirm recovery.

Both servers bind to loopback. If port 8080 is occupied, set `$env:SERVER_PORT = '8081'` in the backend window before starting Spring Boot and `$env:HOMECLOUD_API_TARGET = 'http://127.0.0.1:8081'` in the frontend window before starting Vite. If port 5173 is occupied, use `npm.cmd run dev -- --port 5174` and open the corresponding URL.

## Build and test

Run `.\mvnw.cmd verify` from `backend\` to run backend tests and package the application. With the frontend dependencies installed, run `npm.cmd test` and `npm.cmd run build` from `frontend\` to run tests, type-check and bundle the frontend.

The Vite proxy is for local development. A future deployment needs same-origin routing for the frontend build and the API. PostgreSQL setup belongs to roadmap issue 2.

When staging the Maven Wrapper from Windows, use `git add --chmod=+x -- backend/mvnw` to record the executable bit for Unix checkouts.

## Design sources

- [Requirements](docs/REQUIREMENTS.md)
- [Architecture](docs/ARCHITECTURE.md)
- [Database](docs/DATABASE.md)
- [API](docs/API.md)
- [Decisions](docs/DECISIONS.md)
- [Implementation roadmap](docs/ROADMAP.md)
- [Agent instructions](AGENTS.md)
