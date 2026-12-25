CREATE TABLE users (
    id UUID PRIMARY KEY,
    username VARCHAR(50) COLLATE "C" NOT NULL UNIQUE,
    email VARCHAR(255) COLLATE "C" NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    role VARCHAR(20) NOT NULL DEFAULT 'USER' CHECK (role IN ('USER', 'ADMIN')),
    is_active BOOLEAN NOT NULL DEFAULT true,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE folders (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL REFERENCES users (id) ON DELETE RESTRICT,
    parent_id UUID,
    name VARCHAR(255) COLLATE "C" NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT folders_owner_and_id UNIQUE (owner_id, id),
    CONSTRAINT folders_owner_and_parent FOREIGN KEY (owner_id, parent_id)
        REFERENCES folders (owner_id, id) ON DELETE RESTRICT,
    CONSTRAINT folders_name_in_directory UNIQUE NULLS NOT DISTINCT (owner_id, parent_id, name),
    CONSTRAINT folders_no_self_parent CHECK (parent_id <> id),
    CONSTRAINT folders_valid_name CHECK (
        name NOT IN ('', '.', '..') AND name !~ U&'[[:cntrl:]\0080-\009F]'
        AND position('/' IN name) = 0 AND position(chr(92) IN name) = 0
    )
);

CREATE TABLE files (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL REFERENCES users (id) ON DELETE RESTRICT,
    folder_id UUID,
    name VARCHAR(255) COLLATE "C" NOT NULL,
    storage_key VARCHAR(255) NOT NULL UNIQUE,
    mime_type VARCHAR(255) NOT NULL,
    size_bytes BIGINT NOT NULL CHECK (size_bytes >= 0),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT files_owner_and_folder FOREIGN KEY (owner_id, folder_id)
        REFERENCES folders (owner_id, id) ON DELETE RESTRICT,
    CONSTRAINT files_name_in_directory UNIQUE NULLS NOT DISTINCT (owner_id, folder_id, name),
    CONSTRAINT files_valid_name CHECK (
        name NOT IN ('', '.', '..') AND name !~ U&'[[:cntrl:]\0080-\009F]'
        AND position('/' IN name) = 0 AND position(chr(92) IN name) = 0
    )
);

CREATE TABLE storage_quotas (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL UNIQUE REFERENCES users (id) ON DELETE RESTRICT,
    limit_bytes BIGINT NOT NULL CHECK (limit_bytes >= 0),
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE activity_logs (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users (id) ON DELETE RESTRICT,
    action VARCHAR(50) NOT NULL,
    resource_type VARCHAR(30) NOT NULL,
    resource_id UUID,
    details JSONB,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX activity_logs_user_and_created_at ON activity_logs (user_id, created_at);
