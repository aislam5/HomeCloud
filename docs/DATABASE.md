# Database design

PostgreSQL; Flyway versioned migrations; UUID primary keys; TIMESTAMPTZ timestamps; BIGINT byte counts. All fields required unless otherwise noted. Store normalized email/username under an explicitly documented case policy.

| Table | Fields |
|---|---|
| users | id UUID PK, username VARCHAR(50) unique, email VARCHAR(255) unique, password_hash VARCHAR(255), role VARCHAR(20) USER/ADMIN default USER, is_active BOOLEAN default true, created_at, updated_at |
| folders | id UUID PK, owner_id UUID FK users, parent_id UUID nullable FK folders, name VARCHAR(255), created_at, updated_at |
| files | id UUID PK, owner_id UUID FK users, folder_id UUID nullable FK folders, name VARCHAR(255), storage_key VARCHAR(255) unique, mime_type VARCHAR(255), size_bytes BIGINT >=0, created_at, updated_at |
| storage_quotas | id UUID PK, user_id UUID unique FK users, limit_bytes BIGINT >=0, updated_at |
| activity_logs | id UUID PK, user_id UUID FK users, action VARCHAR(50), resource_type VARCHAR(30), resource_id UUID nullable, details JSONB nullable, created_at |
| upload_reservations | storage_id UUID PK, owner_id UUID FK users, reserved_bytes BIGINT >=0, cleanup_requested BOOLEAN, created_at, retry_after |
| file_deletions | file_id UUID PK, owner_id UUID, retry_after TIMESTAMPTZ. Composite owner/file reference to files. |

Root files/folders use NULL folder_id/parent_id. Folder parents must share the owner's ID. Files and folders may not be moved to another user's folder. Self-referencing folder hierarchy must be acyclic; concurrent moves must not introduce cycles. Prefer composite foreign keys for owner consistency and service validation as needed.

Enforce uniqueness of names in each directory including root (NULL-aware constraints/indexes). Cross-type file/folder name collisions require an explicit coordinated invariant; choose and test a transactional strategy before implementing. Document case policy independently of OS paths. Physical filenames use opaque storage keys. Limit names and reject path separators, control characters and traversal components.

The foundation compares canonical account identifiers exactly using PostgreSQL's `C` collation. Authentication must apply one documented normalization policy before writing or looking up an identifier. File and folder display names also compare exactly using `C` collation. Case variants and different Unicode character sequences are distinct. Opaque storage keys keep these rules independent of Windows filesystem naming.

V2 rejects names made entirely of Unicode whitespace and names containing explicit Unicode bidirectional control characters. Ordinary right-to-left text and internal spaces are valid. V2 uses `C` collation for storage keys and rejects blank MIME values and values containing a carriage return or line feed. When download is implemented, parse and validate the media type before using it as a response header, with `application/octet-stream` as the fallback. The database check alone does not establish that a value is a valid media type.

The initial migration covers same-owner references, per-type uniqueness including root, and direct self-parent rejection. Folder writes and upload transactions use the owner-row lock protocol in the [storage and recovery ADR](adr/0001-storage-consistency.md) for cross-type names. Folder moves also check multi-folder cycles under this lock.

Quota admission adds committed file sizes and the owner's outstanding byte reservations under the owner and quota row locks. V3 indexes reservations by owner for admission and by retry time for reconciliation. Finalization replaces the reservation with file metadata and an upload activity row in one transaction. Cleanup releases the reservation after removing both possible disk objects.

Indexes: files(owner_id, folder_id), folders(owner_id, parent_id), activity_logs(user_id, created_at); unique constraints on account identifiers, storage keys and per-user quotas. Use FK restrict for non-empty folders; no destructive cascading through user data. Log deletion without a FK on historical resource_id. Account deletion is out of scope.

The directory uniqueness constraints provide indexes with the `(owner_id, folder_id)` and `(owner_id, parent_id)` prefixes used for listing and foreign key checks.

An activity pagination check over 20,000 temporary per-user entries with timestamp ties used the existing index for descending timestamp order and incremental sort for UUID ties. The first 20 entries completed in 0.057 ms locally. The current index is retained. Larger histories and deeper offset pages can be measured when operational usage requires them.

Dashboard summaries use a repeatable-read snapshot. Activity pages select only public fields and sort timestamp and UUID descending. Folder operations append activity atomically with their changes. Administrator quota checks sum all file rows and upload reservations with PostgreSQL numeric arithmetic while holding the target owner and quota locks. Acting and target accounts are locked in UUID order before administrator writes to avoid cross-account audit foreign-key deadlocks.

Use migrations to define constraints. Hibernate schema validation, not automatic schema modification in deployment.

V4 records pending file deletions. The file row retains its name, parent reference, and quota usage until disk removal succeeds. Read queries exclude rows with a deletion intent. Finalization removes the intent and file and appends activity in one owner-locked transaction. The due-time index supports bounded recovery batches.
