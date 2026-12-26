package com.homecloud.files;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class FileMetadataRepository {
    private static final String COLUMNS = "id, name, size_bytes, mime_type, folder_id, created_at, updated_at";
    private static final String AVAILABLE = "owner_id = :owner AND NOT EXISTS"
            + " (SELECT 1 FROM file_deletions WHERE file_id = files.id)";
    private static final String DIRECTORY = AVAILABLE + " AND folder_id IS NOT DISTINCT FROM CAST(:folder AS uuid)";
    private final JdbcClient jdbc;

    FileMetadataRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<FileResponse> find(UUID owner, UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM files WHERE " + AVAILABLE + " AND id = :id")
                .param("owner", owner).param("id", id).query((row, index) -> read(row)).optional();
    }

    long count(UUID owner, UUID folder) {
        return jdbc.sql("SELECT count(*) FROM files WHERE " + DIRECTORY)
                .param("owner", owner).param("folder", folder).query(Long.class).single();
    }

    List<FileResponse> list(UUID owner, UUID folder, int size, long offset) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM files WHERE " + DIRECTORY
                + " ORDER BY name, id LIMIT :size OFFSET :offset")
                .param("owner", owner).param("folder", folder).param("size", size).param("offset", offset)
                .query((row, index) -> read(row)).list();
    }

    boolean nameTaken(UUID owner, UUID folder, String name, UUID exceptFile) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM folders WHERE owner_id = :owner
                    AND parent_id IS NOT DISTINCT FROM CAST(:folder AS uuid) AND name = :name)
                OR EXISTS (SELECT 1 FROM files WHERE owner_id = :owner
                    AND folder_id IS NOT DISTINCT FROM CAST(:folder AS uuid) AND name = :name AND id <> :except)
                """).param("owner", owner).param("folder", folder).param("name", name).param("except", exceptFile)
                .query(Boolean.class).single();
    }

    FileResponse update(UUID owner, UUID id, String name, UUID folder) {
        return jdbc.sql("UPDATE files SET name = :name, folder_id = :folder, updated_at = statement_timestamp()"
                + " WHERE " + AVAILABLE + " AND id = :id RETURNING " + COLUMNS)
                .param("owner", owner).param("id", id).param("name", name).param("folder", folder)
                .query((row, index) -> read(row)).single();
    }

    void recordActivity(UUID owner, UUID id, String action) {
        jdbc.sql("""
                INSERT INTO activity_logs (id, user_id, action, resource_type, resource_id, created_at)
                VALUES (:id, :owner, :action, 'FILE', :file, statement_timestamp())
                """).param("id", UUID.randomUUID()).param("owner", owner).param("action", action).param("file", id)
                .update();
    }

    private static FileResponse read(ResultSet row) throws SQLException {
        return new FileResponse(row.getObject("id", UUID.class), row.getString("name"), row.getLong("size_bytes"),
                row.getString("mime_type"), row.getObject("folder_id", UUID.class),
                row.getObject("created_at", OffsetDateTime.class).toInstant(),
                row.getObject("updated_at", OffsetDateTime.class).toInstant());
    }
}
