# Requirements

## Vision
Build a self-hosted cloud storage and infrastructure management platform for personal use and learning system design. No paid cloud infrastructure is required. Hardware, electricity and optional AI services may cost money.

## MVP (P0)
- Anyone who can reach the service may register; new users always receive the USER role and a default quota.
- Login, logout, current user, admin account management and quota assignment.
- Users upload, download, list, rename, move and permanently delete their own files.
- Users create, list, rename, move and delete their own folders. Root is represented by a null parent. Reject deletion of non-empty folders in MVP.
- Dashboard shows storage consumption, file/folder counts and recent activity.
- Admin can list users, activate/deactivate accounts and set quotas. No implicit access to private file contents.
- Deploy for private access using Tailscale; do not expose registration or APIs to the public internet.

## Later releases
P1: search, permission-based file sharing, collaboration, server monitoring.
P2: recycle bin, backups/versioning, application lifecycle management, AI/document retrieval, multi-server support.

## Quality requirements
- Hash passwords using a maintained password encoder; validate all inputs; enforce ownership on every object operation; rate-limit authentication attempts; protect state-changing requests against CSRF.
- Stream uploads/downloads; do not load entire files into memory. Default limit: 1 GB per upload and 10 GB per user (proposed defaults); enforce quotas concurrently and respect physical disk capacity.
- No user-controlled filesystem paths or file execution. Store using opaque identifiers outside the web root.
- Recover or reconcile incomplete file writes/deletes; test failure paths.
- Structured logs without secrets or document content; readiness/health checks; documentation and repeatable automated tests.
- Support native Windows development and deployment. Keep paths configurable, allowing Linux hosting later. Responsive UI; no WSL or VM prerequisite.
- Proposed session timeout: 30 minutes of inactivity. Use HTTPS for deployment; allow HTTP only for local development with an explicit development configuration.
