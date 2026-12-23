# REST API contract

Prefix /api/v1. JSON except multipart upload and binary downloads. UUID identifiers; camelCase JSON; UTC ISO-8601 times. List endpoints use page (zero-based), size (bounded) and optional folderId/parentId referring to root when omitted. Use deterministic sorting with ID tie breaker. A page includes items, page, size, totalItems, totalPages. Authenticated endpoints derive owner from the session.

| Method | Path | Purpose |
|---|---|---|
| GET | /health | Check whether the HTTP application is responding; 200 |
| POST | /auth/register | Create USER with default quota; 201 |
| POST | /auth/login | Authenticate and rotate session; 200 |
| POST | /auth/logout | Invalidate session; 204 |
| GET | /auth/me | Current user; 200 |
| GET | /auth/csrf | Bootstrap CSRF token for SPA; 200 (recommended addition) |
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

The bootstrap adds one health endpoint alongside the 22 approved feature endpoints and one proposed CSRF bootstrap endpoint. Confirm exact token transport with Spring Security implementation. Obtain a fresh token after login/logout as necessary. No password hash, tokens, absolute paths or storage keys in resource responses.

## Health check

`GET /api/v1/health` requires no credentials and returns `200 OK` with the JSON body `{"status":"UP"}`. It checks HTTP application liveness only. It exposes no host information and performs no dependency checks.

## Request/response shapes
- Register: {username,email,password}; response {id,username,email,role}. Login: {username,password} (proposed identifier), returns public user details and session cookie.
- Create folder: {name,parentId}; response {id,name,parentId,createdAt,updatedAt}. 
- Upload: multipart file (binary) and optional folderId; response {id,name,sizeBytes,mimeType,folderId,createdAt,updatedAt}.
- PATCH file: {name?,folderId?}; PATCH folder: {name?,parentId?}. Omitted field stays unchanged; explicit null moves to root. Reject empty/unsupported updates.
- Storage usage: {usedBytes,limitBytes}. Dashboard: {fileCount,folderCount,usedBytes,limitBytes,recentActivity}.
- Admin account update: {isActive}; quota: {limitBytes}. Never accept user role via registration or generic account update.
- Activity: {id,action,resourceType,resourceId,createdAt,details} sanitized for user visibility.

## Errors
JSON {status,code,message}; optional fieldErrors for validation. Use 400 invalid request, 401 no session, 403 denied/quota, 404 missing or other owner's resource, 409 duplicate/conflict/non-empty folder, 413 upload too large, 429 rate limit, 500 unexpected, 507 physical storage exhausted. Never leak stack traces or physical paths.
