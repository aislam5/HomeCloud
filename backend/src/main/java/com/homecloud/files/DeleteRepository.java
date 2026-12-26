package com.homecloud.files;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class DeleteRepository {
    private final JdbcClient jdbc;

    DeleteRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Deletion> find(UUID owner, UUID id) {
        return jdbc.sql("SELECT storage_key FROM files WHERE owner_id = :owner AND id = :id")
                .param("owner", owner).param("id", id)
                .query((row, index) -> new Deletion(owner, id, row.getString("storage_key"))).optional();
    }

    void request(Deletion deletion) {
        jdbc.sql("""
                INSERT INTO file_deletions (file_id, owner_id) VALUES (:id, :owner)
                ON CONFLICT (file_id) DO NOTHING
                """).param("id", deletion.id()).param("owner", deletion.owner()).update();
    }

    boolean pending(Deletion deletion) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM file_deletions d JOIN files f ON f.id = d.file_id
                    WHERE d.file_id = :id AND d.owner_id = :owner AND f.owner_id = :owner AND f.storage_key = :key)
                """).param("id", deletion.id()).param("owner", deletion.owner()).param("key", deletion.key())
                .query(Boolean.class).single();
    }

    void finish(Deletion deletion) {
        jdbc.sql("DELETE FROM file_deletions WHERE owner_id = :owner AND file_id = :id")
                .param("owner", deletion.owner()).param("id", deletion.id()).update();
        jdbc.sql("DELETE FROM files WHERE owner_id = :owner AND id = :id")
                .param("owner", deletion.owner()).param("id", deletion.id()).update();
        jdbc.sql("""
                INSERT INTO activity_logs (id, user_id, action, resource_type, resource_id, created_at)
                VALUES (:activity, :owner, 'FILE_DELETED', 'FILE', :id, statement_timestamp())
                """).param("activity", UUID.randomUUID()).param("owner", deletion.owner())
                .param("id", deletion.id()).update();
    }

    List<Deletion> due() {
        return jdbc.sql("""
                SELECT d.owner_id, d.file_id, f.storage_key FROM file_deletions d JOIN files f ON f.id = d.file_id
                WHERE d.retry_after <= statement_timestamp() ORDER BY d.retry_after, d.file_id LIMIT 64
                """).query((row, index) -> new Deletion(row.getObject("owner_id", UUID.class),
                        row.getObject("file_id", UUID.class), row.getString("storage_key"))).list();
    }

    void defer(Deletion deletion) {
        jdbc.sql("""
                UPDATE file_deletions SET retry_after = statement_timestamp() + INTERVAL '1 minute'
                WHERE owner_id = :owner AND file_id = :id
                """).param("owner", deletion.owner()).param("id", deletion.id()).update();
    }

    record Deletion(UUID owner, UUID id, String key) {}
}
