# HomeCloud

A self-hosted personal cloud and homelab management platform, starting with private file storage over a home network or Tailscale.

This repository is a planning starter, not a working application. Start with docs/ROADMAP.md, then implement one issue at a time. The deployment target is a native Windows desktop; the broken ThinkPad and Linux server are not prerequisites.

## Stack
React, TypeScript, Vite; Java, Spring Boot, Maven; PostgreSQL, Spring Data JPA, Flyway; Spring Security; JUnit, Mockito and Vitest; GitHub Actions. Local filesystem storage behind a storage interface.

## Design sources
- [Requirements](docs/REQUIREMENTS.md)
- [Architecture](docs/ARCHITECTURE.md)
- [Database](docs/DATABASE.md)
- [API](docs/API.md)
- [Decisions](docs/DECISIONS.md)
- [Implementation roadmap](docs/ROADMAP.md)
- [Agent instructions](AGENTS.md)

No application code or secrets are included. The first implementation issue bootstraps the development environment.
