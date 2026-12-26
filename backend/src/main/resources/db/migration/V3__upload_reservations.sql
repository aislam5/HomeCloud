CREATE TABLE upload_reservations (
    storage_id UUID PRIMARY KEY,
    owner_id UUID NOT NULL REFERENCES users (id) ON DELETE RESTRICT,
    reserved_bytes BIGINT NOT NULL CHECK (reserved_bytes >= 0),
    cleanup_requested BOOLEAN NOT NULL DEFAULT false,
    created_at TIMESTAMPTZ NOT NULL DEFAULT statement_timestamp(),
    retry_after TIMESTAMPTZ NOT NULL DEFAULT statement_timestamp() + INTERVAL '15 minutes'
);

CREATE INDEX upload_reservations_owner ON upload_reservations (owner_id);
CREATE INDEX upload_reservations_retry ON upload_reservations (retry_after, storage_id);
