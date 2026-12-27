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

The listed routes are implemented. Resource responses omit internal values such as password hashes, physical paths, and storage keys. The frontend feature screens are a later roadmap item.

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

## Folder management

- `GET /api/v1/folders` lists immediate child folders. Omit `parentId` for root, or supply a folder UUID to list its children. The default page is `0`, the default size is `20`, and size must be between `1` and `100`. Results sort by exact name and then UUID.
- `POST /api/v1/folders` accepts `name` and an optional `parentId`. The response is `201` with a `Location` header. The create, read, and patch responses include `id`, `name`, `parentId`, `createdAt`, and `updatedAt`. A null parent represents root.
- `GET /api/v1/folders/{id}/contents` uses the same pagination and returns one list of immediate children. Each item includes `id`, `name`, `type`, `createdAt`, `updatedAt`, `sizeBytes`, and `mimeType`. The type is `folder` or `file`. Size and MIME type are null for folders. If a file and folder have matching sort keys, type breaks the tie.
- `PATCH /api/v1/folders/{id}` accepts `name`, `parentId`, or both. Omitting a field keeps its value. Explicit `parentId: null` moves the folder to root. Empty patches and unsupported fields return `400`.
- `DELETE /api/v1/folders/{id}` returns `204` for an empty folder. A folder containing a file or subfolder returns `409 FOLDER_NOT_EMPTY`.

Use the same authenticated session and CSRF rules as the auth endpoints. Missing folders and folders belonging to someone else both return `404`. Folder and file names share a directory namespace. A conflicting name returns `409 NAME_TAKEN`, and an invalid ancestor chain returns `409 FOLDER_CYCLE`.

## Request/response shapes
- Registration, login, session and CSRF request shapes are described above.
- Folder request and response shapes are described above.
- Upload: multipart file (binary) and optional folderId; response {id,name,sizeBytes,mimeType,folderId,createdAt,updatedAt}.
- PATCH file: {name?,folderId?}. Omitted fields keep their value and explicit null moves the file to root. Empty patches and unsupported fields are rejected.
- Storage usage: {usedBytes,limitBytes}. Dashboard: {fileCount,folderCount,usedBytes,limitBytes,recentActivity}.
- Admin account update: {isActive}; quota: {limitBytes}. Never accept user role via registration or generic account update.
- Activity: {id,action,resourceType,resourceId,createdAt,details} sanitized for user visibility.

## File uploads and downloads

`POST /api/v1/files` requires an authenticated session and a valid CSRF request header. Send `multipart/form-data` with an optional `folderId` text part containing the destination UUID, then one `file` part with a filename. Omit `folderId` for the account's root. The file part must come last. A successful response returns `201`, public file metadata, and a `Location` header for the download route.

Quota is reserved before file bytes are written. With a request `Content-Length`, the reservation uses the smaller of that length and the configured file limit. The request length includes multipart framing, so an upload close to the quota can exceed it even when the file itself would fit. With no request length, the reservation uses the full configured limit. Only the actual file size is charged after commit. Oversized files return `413`, insufficient quota returns `403 QUOTA_EXCEEDED`, and confirmed insufficient volume space returns `507 DISK_FULL`.

Upload returns `404` if the destination folder is missing or belongs to another account. A conflicting file or folder name returns `409 NAME_TAKEN`. If another request changes the destination or claims the name while the upload streams, the same checks run again before commit.

`GET /api/v1/files/{id}/download` returns the owner's committed bytes with `Content-Type: application/octet-stream`, `Content-Disposition: attachment` and the file's byte length. Filenames appear in the attachment header with UTF-8 encoding. Missing files and files that belong to someone else return `404`. A committed record whose bytes cannot be opened returns a generic `500`.

## File metadata and lifecycle

`GET /api/v1/files` lists the owner's immediate files in root or the supplied `folderId`. Results sort by exact name and UUID. The default page is `0`, size defaults to `20`, and size must be between `1` and `100`. The page includes `items`, `page`, `size`, `totalItems`, and `totalPages`. `GET /api/v1/files/{id}` returns the same public metadata as upload.

`PATCH /api/v1/files/{id}` accepts `name`, `folderId`, or both. Omitted fields retain their values. Explicit `folderId: null` moves to root. Empty patches, null names, unsupported fields, invalid names, and malformed UUIDs return `400`. Missing files and foreign files or destinations return `404`. Directory name conflicts with files or folders return `409 NAME_TAKEN`. A successful rename or move preserves the stored bytes.

`DELETE /api/v1/files/{id}` requires a CSRF token and returns `204` after physical removal and metadata finalization. If the object is busy or removal fails, it returns `503 DELETE_PENDING`. The durable intent remains for automatic retry. Pending files disappear from listing, metadata lookup, folder contents, and new downloads, while their directory name and quota usage remain reserved. A repeated DELETE can retry a pending intent. Once complete, another DELETE returns `404`.

Each write uses the existing session and CSRF protection. Rename, move, upload finalization, and deletion intent share the owner lock. Deleting a folder remains forbidden while it holds a pending file deletion.

## Dashboard, activity, and administration

`GET /api/v1/storage/usage` returns the signed-in account's `{usedBytes,limitBytes}`. Usage includes committed file rows pending physical deletion. Upload reservations affect admission checks and are released on completion or cleanup.

`GET /api/v1/dashboard/summary` returns `{fileCount,folderCount,usedBytes,limitBytes,recentActivity}` from one database snapshot. File count excludes pending deletions. Folder count includes all owned folders. Recent activity contains up to ten entries from the same owner's history.

`GET /api/v1/activity` accepts `page` and `size`, defaulting to `0` and `20`, with size between `1` and `100`. It returns the standard page envelope sorted by `createdAt` descending and UUID descending. Each activity contains `id`, `action`, `resourceType`, `resourceId`, `createdAt`, and `details`. Details currently contain an empty object. Historical JSON details remain internal. Folder operations, file operations, and administrator changes record activity within their write transactions. Administrator actions appear in the acting administrator's history.

`GET /api/v1/admin/users` requires ADMIN and returns a page sorted by canonical username and UUID. Each item contains `id`, `username`, `email`, `role`, `isActive`, `createdAt`, and `updatedAt`.

`PATCH /api/v1/admin/users/{id}` accepts exactly `{isActive:boolean}` and returns the updated public account. It requires ADMIN and a valid CSRF header. Deactivation invalidates access on the account's next request. An administrator attempting to deactivate their own account receives `409 SELF_DEACTIVATION`.

`PATCH /api/v1/admin/users/{id}/quota` accepts exactly `{limitBytes:integer}` in the nonnegative signed 64-bit range and returns `{limitBytes}`. It requires ADMIN and CSRF. A limit below committed usage plus active upload reservations returns `409 QUOTA_IN_USE`. Pending file deletions remain charged until physical removal completes. Missing target accounts return `404`, invalid bodies return `400`, and regular users receive `403` on administrator routes.

Administrator writes lock the actor and target account rows in UUID order and revalidate the actor's active ADMIN role. Quota changes then lock the target quota row. Upload and quota decisions serialize on the target owner row.

## Errors
JSON {status,code,message}; optional fieldErrors for validation. Use 400 invalid request, 401 no session, 403 denied/quota, 404 missing or other owner's resource, 409 duplicate/conflict/non-empty folder, 413 upload too large, 429 rate limit, 500 unexpected, 507 physical storage exhausted. Never leak stack traces or physical paths.
