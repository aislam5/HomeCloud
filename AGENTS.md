# Coding agent instructions

You are an implementation assistant. The human technical lead owns scope, architecture, and merge decisions.

Read README.md, docs/REQUIREMENTS.md, docs/ARCHITECTURE.md, docs/DATABASE.md, docs/API.md, docs/DECISIONS.md and the assigned issue before changes.

- Start with a short implementation plan and identify assumptions, affected files, security implications, test strategy and any design conflict. Wait for human approval of a material architectural or scope change.
- Work only on the assigned issue/feature branch; avoid unrelated edits and unrequested dependencies.
- Follow package-by-feature architecture; use DTOs for API boundaries, service-layer business rules, repository data access, Flyway migrations, and a filesystem abstraction.
- Never add real secrets, credentials, private files, DB dumps or machine-specific paths to source control. Never weaken auth or disable CSRF to make tests pass. Use an isolated test DB/data directory. No destructive operations against real data.
- Check official version compatibility before adding dependencies. Prefer clear, small, readable implementations over premature abstractions.
- Write tests for success, failure, access denial, validation, and relevant concurrency/failure cases. Run targeted tests and broader checks as appropriate. Do not invent test results.
- Show a summary, files changed, exact verification commands and results, remaining risks, and a suggested manual test. Explain important code in plain language when asked.
- Update [the engineering notebook](docs/ENGINEERING_NOTEBOOK.md) for each project change before calling it complete. Explain what changed, what each affected source, config, test, or documentation file contributes, how the flow works, why the design was chosen, and what was verified. Group files with the same purpose. Refresh the current flow when behavior changes and label proposed work clearly. Link the issue or PR when available.
- Do not push/merge or deploy without the human's explicit direction. A second agent/session should review diffs independently. Human must understand and approve code before merge.
