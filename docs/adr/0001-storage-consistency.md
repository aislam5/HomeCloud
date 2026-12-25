# Storage consistency, quota reservations, and recovery

Status: Proposed for the folder and file features. Roadmap item 2 defines the transaction protocol. Items 4–7 add the writers and their tests.

## Directory writes

Serialize structural writes by owner. At PostgreSQL's Read Committed isolation, acquire a lock on the owner's `users` row in a separate statement before issuing any resource lookups. Then resolve the source and destination within that owner, recheck names against both `files` and `folders`, and walk the proposed folder's parent chain before a move. Null destinations refer to the owner's root. Include upload finalization, folder create/move/delete, and file rename/move/delete in the same locking protocol. Check conflicts and update metadata in one transaction. Keep existing per-type uniqueness and ownership constraints as database enforcement.

An upload checks the name and destination when it reserves quota and rechecks both when it commits metadata. A conflicting directory change can win while bytes are streaming. In that case, reject finalization and let the upload cleanup remove staged bytes and release its reservation. Test file-versus-folder races at root and in a nested destination, and opposing folder moves under simultaneous transactions.

## Quota and upload

Store a durable operation record with a server-generated operation ID, owner, opaque storage key, reserved byte count, and operation state. Count committed file sizes plus active reservations under the per-user quota. When a transaction needs both locks, acquire the owner row before the quota row, and then work with operation and resource rows. Quota limit changes also acquire these locks. Reject a decrease below committed usage plus reservations, and return a conflict so the administrator can retry once usage changes.

1. In a short transaction, verify the destination and reserve the declared upper bound. Validate the limit and size without overflow. Preserve at most that many bytes while streaming.
2. Stream into a private temporary location on the same volume as the final object. Check free space, enforce a safety reserve and handle exhaustion during writes, since other processes can consume capacity after any check. Use the storage provider to move a complete, validated object to its final opaque location.
3. Under the same transaction lock order, recheck the destination and name. Insert committed file metadata, record the upload activity and release the reservation atomically. Return success after this commit. Only committed, available file records are downloadable.

Persist the intent before writing bytes so a crash can be reconciled. Use one cross-process exclusive filesystem lock per operation, with its location derived from the durable operation ID. An active worker holds that lock while touching files and performing the short finalization transaction. Recovery acquires the same lock before any cleanup and rechecks the current database state after acquisition. A worker must recheck its operation state after acquiring the lock and before writing. A worker whose operation has been canceled cannot start or resume writing. Avoid waiting for this lock from inside a database transaction.

If an upload dies before its database commit, recovery may cancel it. Mark cleanup pending, remove both temporary and finalized objects idempotently, then release the reservation and mark cleanup complete in a short transaction. A crash after moving the object but before committing metadata follows the same cleanup path. If the metadata commit succeeded, keep the final object even if the HTTP response was lost. Retry cleanup on transient filesystem errors and retain sufficient state to resume after another crash. Age thresholds distinguish recent operations from cleanup candidates, and the exclusive lock protects active operations even when a transfer runs for a long time. Design lock-file cleanup so failed or late workers cannot acquire two distinct locks for the same operation.

## Deletion

Commit a delete intent before deleting the object. Once the intent commits, hide the file from listing and new downloads, and keep its metadata, name and quota usage until physical deletion completes. Retry deletion by operation ID. Treat a missing object as successful physical removal once the same durable intent has been confirmed. If an open reader prevents deletion on Windows, retain the intent and try again. After physical removal, finalize in a short transaction by removing metadata and recording activity atomically. Reconciliation resumes either pending step on restart.

Before shipping upload or delete, prove the protocol on PostgreSQL and the native Windows storage provider. Exercise reservation races, quota changes during upload, a crash at each database/filesystem boundary, retry after partial cleanup, active writers during reconciliation, Windows open-file behavior, and exhaustion while streaming.
