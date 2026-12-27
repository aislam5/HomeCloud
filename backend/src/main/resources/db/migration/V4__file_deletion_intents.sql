ALTER TABLE files ADD CONSTRAINT files_owner_and_id UNIQUE (owner_id, id);

CREATE TABLE file_deletions (
    file_id UUID PRIMARY KEY,
    owner_id UUID NOT NULL,
    retry_after TIMESTAMPTZ NOT NULL DEFAULT statement_timestamp(),
    CONSTRAINT deletion_owner_and_file FOREIGN KEY (owner_id, file_id)
        REFERENCES files (owner_id, id) ON DELETE RESTRICT
);

CREATE INDEX file_deletions_retry ON file_deletions (retry_after, file_id);
