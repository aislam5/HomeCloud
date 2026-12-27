package com.homecloud.folders;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class FolderRepository {
    private static final String COLUMNS = "id, parent_id, name, created_at, updated_at";
    private static final String FOLDER_SIBLINGS =
            "folder.owner_id = :owner AND folder.parent_id IS NOT DISTINCT FROM CAST(:parent AS uuid)";
    private static final String FILE_SIBLINGS =
            "file.owner_id = :owner AND file.folder_id IS NOT DISTINCT FROM CAST(:parent AS uuid)";
    private static final String CONTENTS = """
            SELECT id, name, created_at, updated_at, 'folder' AS type,
                CAST(NULL AS bigint) AS size_bytes, CAST(NULL AS varchar) AS mime_type
            FROM folders folder WHERE %s
            UNION ALL
            SELECT id, name, created_at, updated_at, 'file' AS type, size_bytes, mime_type
            FROM files file WHERE %s
                AND NOT EXISTS (SELECT 1 FROM file_deletions WHERE file_id = file.id)
            """.formatted(FOLDER_SIBLINGS, FILE_SIBLINGS);

    private final JdbcClient jdbc;

    FolderRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public boolean lockOwner(UUID owner) {
        return jdbc.sql("SELECT id FROM users WHERE id = :owner FOR UPDATE")
                .param("owner", owner).query(UUID.class).optional().isPresent();
    }

    public boolean containsFolder(UUID owner, UUID id) {
        return find(owner, id).isPresent();
    }

    Optional<FolderRow> find(UUID owner, UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM folders WHERE owner_id = :owner AND id = :id")
                .param("owner", owner).param("id", id).query((row, index) -> folder(row)).optional();
    }

    long countFolders(UUID owner, UUID parent) {
        return siblings("SELECT count(*) FROM folders folder WHERE " + FOLDER_SIBLINGS, owner, parent)
                .query(Long.class).single();
    }

    List<FolderRow> listFolders(UUID owner, UUID parent, int size, long offset) {
        return siblings("SELECT " + COLUMNS + " FROM folders folder WHERE " + FOLDER_SIBLINGS
                + " ORDER BY name, id LIMIT :size OFFSET :offset", owner, parent)
                .param("size", size).param("offset", offset).query((row, index) -> folder(row)).list();
    }

    long countContents(UUID owner, UUID parent) {
        return siblings("SELECT count(*) FROM (" + CONTENTS + ") contents", owner, parent)
                .query(Long.class).single();
    }

    List<ContentRow> listContents(UUID owner, UUID parent, int size, long offset) {
        return siblings("SELECT * FROM (" + CONTENTS + ") contents"
                + " ORDER BY name COLLATE \"C\", id, type LIMIT :size OFFSET :offset", owner, parent)
                .param("size", size).param("offset", offset)
                .query((row, index) -> new ContentRow(row.getObject("id", UUID.class), row.getString("name"),
                        instant(row, "created_at"), instant(row, "updated_at"), row.getString("type"),
                        row.getObject("size_bytes", Long.class), row.getString("mime_type")))
                .list();
    }

    public boolean nameTaken(UUID owner, UUID parent, String name, UUID exceptFolder) {
        return siblings("SELECT EXISTS (SELECT 1 FROM folders folder WHERE " + FOLDER_SIBLINGS
                + " AND folder.name = :name AND folder.id IS DISTINCT FROM CAST(:except AS uuid))"
                + " OR EXISTS (SELECT 1 FROM files file WHERE " + FILE_SIBLINGS + " AND file.name = :name)",
                owner, parent).param("name", name).param("except", exceptFolder).query(Boolean.class).single();
    }

    boolean hasContents(UUID owner, UUID folder) {
        return siblings("SELECT EXISTS (SELECT 1 FROM folders folder WHERE " + FOLDER_SIBLINGS + ")"
                + " OR EXISTS (SELECT 1 FROM files file WHERE " + FILE_SIBLINGS + ")", owner, folder)
                .query(Boolean.class).single();
    }

    boolean invalidAncestorChain(UUID owner, UUID parent, UUID moving) {
        // UNION deduplicates an existing cycle. A valid chain must reach a root folder.
        return jdbc.sql("""
                WITH RECURSIVE ancestors(id, parent_id) AS (
                    SELECT id, parent_id FROM folders WHERE owner_id = :owner AND id = :parent
                    UNION
                    SELECT folder.id, folder.parent_id FROM folders folder
                    JOIN ancestors ON folder.id = ancestors.parent_id WHERE folder.owner_id = :owner
                )
                SELECT EXISTS (SELECT 1 FROM ancestors WHERE id = :moving)
                    OR NOT EXISTS (SELECT 1 FROM ancestors WHERE parent_id IS NULL)
                """).param("owner", owner).param("parent", parent).param("moving", moving)
                .query(Boolean.class).single();
    }

    FolderRow insert(UUID owner, UUID parent, String name) {
        return jdbc.sql("""
                INSERT INTO folders (id, owner_id, parent_id, name, created_at, updated_at)
                VALUES (:id, :owner, :parent, :name, statement_timestamp(), statement_timestamp())
                RETURNING
                """ + COLUMNS).param("id", UUID.randomUUID()).param("owner", owner)
                .param("parent", parent).param("name", name).query((row, index) -> folder(row)).single();
    }

    FolderRow update(UUID owner, UUID id, UUID parent, String name) {
        return jdbc.sql("""
                UPDATE folders SET parent_id = :parent, name = :name, updated_at = statement_timestamp()
                WHERE owner_id = :owner AND id = :id RETURNING
                """ + COLUMNS).param("owner", owner).param("id", id).param("parent", parent).param("name", name)
                .query((row, index) -> folder(row)).single();
    }

    void delete(UUID owner, UUID id) {
        jdbc.sql("DELETE FROM folders WHERE owner_id = :owner AND id = :id")
                .param("owner", owner).param("id", id).update();
    }

    void recordActivity(UUID owner, UUID id, String action) {
        jdbc.sql("""
                INSERT INTO activity_logs (id, user_id, action, resource_type, resource_id, created_at)
                VALUES (:activity, :owner, :action, 'FOLDER', :id, statement_timestamp())
                """).param("activity", UUID.randomUUID()).param("owner", owner).param("action", action)
                .param("id", id).update();
    }

    private JdbcClient.StatementSpec siblings(String sql, UUID owner, UUID parent) {
        return jdbc.sql(sql).param("owner", owner).param("parent", parent);
    }

    private static FolderRow folder(ResultSet row) throws SQLException {
        return new FolderRow(row.getObject("id", UUID.class), row.getObject("parent_id", UUID.class),
                row.getString("name"), instant(row, "created_at"), instant(row, "updated_at"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        return row.getObject(column, OffsetDateTime.class).toInstant();
    }

    record FolderRow(UUID id, UUID parentId, String name, Instant createdAt, Instant updatedAt) {}

    record ContentRow(UUID id, String name, Instant createdAt, Instant updatedAt, String type,
            Long sizeBytes, String mimeType) {}
}
