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
class FileRepository {
    private static final String FILE_COLUMNS = "id, name, folder_id, storage_key, mime_type, size_bytes, created_at, updated_at";
    private final JdbcClient jdbc;

    FileRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    boolean active(UUID owner) {
        return jdbc.sql("SELECT is_active FROM users WHERE id = :owner")
                .param("owner", owner).query(Boolean.class).single();
    }

    boolean reserve(UUID owner, UUID key, long bytes) {
        var limit = jdbc.sql("SELECT limit_bytes FROM storage_quotas WHERE user_id = :owner FOR UPDATE")
                .param("owner", owner).query(Long.class).optional();
        if (limit.isEmpty()) {
            return false;
        }
        return jdbc.sql("""
                INSERT INTO upload_reservations (storage_id, owner_id, reserved_bytes)
                SELECT :key, :owner, :bytes
                WHERE CAST(:limit AS numeric) >= CAST(:bytes AS numeric)
                    + (SELECT COALESCE(sum(size_bytes), 0) FROM files WHERE owner_id = :owner)
                    + (SELECT COALESCE(sum(reserved_bytes), 0) FROM upload_reservations WHERE owner_id = :owner)
                """).param("limit", limit.get()).param("key", key).param("owner", owner)
                .param("bytes", bytes).update() == 1;
    }

    FileResponse commitUpload(UUID owner, UUID folder, UUID key, String name, String mime, long size) {
        if (jdbc.sql("""
                DELETE FROM upload_reservations WHERE owner_id = :owner AND storage_id = :key
                    AND NOT cleanup_requested AND reserved_bytes >= :size
                """).param("owner", owner).param("key", key).param("size", size).update() != 1) {
            throw new IllegalStateException("The upload reservation could not be consumed.");
        }
        FileRow file = jdbc.sql("""
                INSERT INTO files (id, owner_id, folder_id, storage_key, name, mime_type, size_bytes, created_at, updated_at)
                VALUES (:id, :owner, :folder, :key, :name, :mime, :size, statement_timestamp(), statement_timestamp())
                RETURNING
                """ + FILE_COLUMNS).param("id", UUID.randomUUID()).param("owner", owner).param("folder", folder)
                .param("key", key.toString()).param("name", name).param("mime", mime).param("size", size)
                .query((row, index) -> readFile(row)).single();
        jdbc.sql("""
                INSERT INTO activity_logs (id, user_id, action, resource_type, resource_id, created_at)
                VALUES (:id, :owner, 'FILE_UPLOADED', 'FILE', :file, statement_timestamp())
                """).param("id", UUID.randomUUID()).param("owner", owner).param("file", file.response().id()).update();
        return file.response();
    }

    Optional<FileRow> find(UUID owner, UUID id) {
        return jdbc.sql("SELECT " + FILE_COLUMNS + " FROM files WHERE owner_id = :owner AND id = :id"
                + " AND NOT EXISTS (SELECT 1 FROM file_deletions WHERE file_id = files.id)")
                .param("owner", owner).param("id", id).query((row, index) -> readFile(row)).optional();
    }

    List<Reservation> dueForRecovery() {
        return jdbc.sql("""
                SELECT owner_id, storage_id FROM upload_reservations WHERE retry_after <= statement_timestamp()
                ORDER BY retry_after, storage_id LIMIT 64
                """).query((row, index) -> new Reservation(row.getObject("owner_id", UUID.class),
                        row.getObject("storage_id", UUID.class))).list();
    }

    boolean markCleanup(UUID owner, UUID key) {
        return jdbc.sql("""
                UPDATE upload_reservations SET cleanup_requested = true,
                    retry_after = statement_timestamp() + INTERVAL '1 minute'
                WHERE owner_id = :owner AND storage_id = :key
                  AND NOT EXISTS (SELECT 1 FROM files WHERE storage_key = :storageKey)
                """).param("owner", owner).param("key", key).param("storageKey", key.toString()).update() == 1;
    }

    void deferRecovery(Reservation reservation) {
        jdbc.sql("""
                UPDATE upload_reservations SET retry_after = statement_timestamp() + INTERVAL '1 minute'
                WHERE owner_id = :owner AND storage_id = :key AND retry_after <= statement_timestamp()
                """).param("owner", reservation.owner()).param("key", reservation.key()).update();
    }

    void release(UUID owner, UUID key) {
        jdbc.sql("DELETE FROM upload_reservations WHERE owner_id = :owner AND storage_id = :key")
                .param("owner", owner).param("key", key).update();
    }

    private static FileRow readFile(ResultSet row) throws SQLException {
        var response = new FileResponse(row.getObject("id", UUID.class), row.getString("name"),
                row.getLong("size_bytes"), row.getString("mime_type"), row.getObject("folder_id", UUID.class),
                row.getObject("created_at", OffsetDateTime.class).toInstant(),
                row.getObject("updated_at", OffsetDateTime.class).toInstant());
        return new FileRow(response, row.getString("storage_key"));
    }

    record FileRow(FileResponse response, String storageKey) {}
    record Reservation(UUID owner, UUID key) {}
}
