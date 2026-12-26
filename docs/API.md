# REST API contract

Prefix /api/v1. JSON except multipart upload and binary downloads. UUID identifiers; camelCase JSON; UTC ISO-8601 times. List endpoints use page (zero-based), size (bounded) and optional folderId/parentId referring to root when omitted. Use deterministic sorting with ID tie breaker. A page includes items, page, size, totalItems, totalPages. Authenticated endpoints derive owner from the session.

| Method | Path | Purpose |
|---|---|---|
| GET | /health | Check whether the HTTP application is responding; 200 |
| POST | /auth/register | Create USER with default quota; 201 |
| POST | /auth/login | Authenticate and rotate session; 200 |
| POST | /auth/logout | Invalidate session; 204 |
| GET | /auth/me | Current user; 200 |
| GET | /auth/csrf | Bootstrap a CSRF token for the current session; 200 |
| GET | /files | List files; 200 |
| POST | /files | Multipart file and optional folderId; 201 |
| GET | /files/{id} | Metadata; 200 |
| GET | /files/{id}/download | Stream authorized file as attachment; 200 |
| PATCH | /files/{id} | Rename/move; 200 |
| DELETE | /files/{id} | Permanently delete; 204 |
| GET | /folders | List folders; 200 |
| POST | /folders | Create folder; 201 |
| GET | /folders/{id} | Folder metadata; 200 |
| GET | /folders/{id}/contents | List immediate contents; 200 |
| PATCH | /folders/{id} | Rename/move; 200 |
| DELETE | /folders/{id} | Delete empty folder; 204 |
| GET | /dashboard/summary | File/folder counts, usage, recent activity; 200 |
| GET | /storage/usage | Used/limit bytes; 200 |
| GET | /activity | Paged activity history; 200 |
| GET | /admin/users | Admin-only list; 200 |
| PATCH | /admin/users/{id} | Admin-only account status; 200 |
| PATCH | /admin/users/{id}/quota | Admin-only limitBytes update; 200 |

The auth routes and HTTP health check are implemented. The other routes describe planned features. Resource responses omit internal values such as password hashes, physical paths, and storage keys.

## Health check

`GET /api/v1/health` requires no credentials and returns `200 OK` with the JSON body `{"status":"UP"}`. It checks HTTP application liveness only. It exposes no host information and performs no dependency checks.

## Authentication and sessions

1. Call `GET /api/v1/auth/csrf` and keep the session cookie. Use the returned `headerName` and `token` as a request header on registration, login, logout, and other unsafe requests.
2. Register with `{username,email,password}`. A successful response contains `{id,username,email,role}` with role `USER`, and the database creates the account and its 10,000,000,000-byte quota in one transaction. Registration leaves login to a separate request.
3. Log in with `{username,password}`. The response contains the public user fields and a rotated session cookie. Fetch a new CSRF token after login before the next unsafe request.
4. Send the session cookie to `GET /api/v1/auth/me` to read the current account. A missing or inactive account cannot use an existing session.
5. Send `POST /api/v1/auth/logout` with a valid token to invalidate the session. The response is `204 No Content`. Fetch a fresh token if the browser needs another session.

Passwords are accepted as supplied with at least 12 Unicode code points and at most 72 UTF-8 bytes. Usernames and email addresses are stripped and lowercased with a locale-independent policy. Usernames use 3 to 50 ASCII letters, digits, dots, underscores, or hyphens and start with a letter or digit. Email addresses use conventional ASCII syntax with a maximum of 255 characters.

Requests with unknown fields, including a supplied registration role, receive `400`. Duplicate username or email receives `409`. Invalid login credentials receive the same `401` response for unknown, inactive, or mismatched accounts. An unsafe request needs a valid session and CSRF token. Rejected requests without a session return `403` without creating one.

A CSRF session opened before login expires after at most 60 seconds of inactivity. Fetch a fresh token if it expires before submitting the form. Login restores the configured authenticated session timeout, which defaults to 30 minutes. Refreshing a token in an existing session uses no new-session allowance.

Per 60-second window, each connected peer can start 30 CSRF sessions, submit 30 processed logins, and submit 10 registrations. A validly formatted login also counts toward 10 attempts for its peer and canonical username pair and 100 attempts for that username across peers. A limited request receives `429` with `Retry-After`. The buckets are in memory and reset on restart. Behind a reverse proxy, clients may share a bucket based on the address of the proxy until trusted forwarding is configured.

## Request/response shapes
- Registration, login, session and CSRF request shapes are described above.
- Create folder: {name,parentId}; response {id,name,parentId,createdAt,updatedAt}. 
- Upload: multipart file (binary) and optional folderId; response {id,name,sizeBytes,mimeType,folderId,createdAt,updatedAt}.
- PATCH file: {name?,folderId?}; PATCH folder: {name?,parentId?}. Omitted field stays unchanged; explicit null moves to root. Reject empty/unsupported updates.
- Storage usage: {usedBytes,limitBytes}. Dashboard: {fileCount,folderCount,usedBytes,limitBytes,recentActivity}.
- Admin account update: {isActive}; quota: {limitBytes}. Never accept user role via registration or generic account update.
- Activity: {id,action,resourceType,resourceId,createdAt,details} sanitized for user visibility.

## Errors
JSON {status,code,message}; optional fieldErrors for validation. Use 400 invalid request, 401 no session, 403 denied/quota, 404 missing or other owner's resource, 409 duplicate/conflict/non-empty folder, 413 upload too large, 429 rate limit, 500 unexpected, 507 physical storage exhausted. Never leak stack traces or physical paths.
