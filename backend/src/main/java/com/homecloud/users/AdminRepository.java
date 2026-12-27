package com.homecloud.users;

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
class AdminRepository {
    private static final String COLUMNS = "id, username, email, role, is_active, created_at, updated_at";
    private final JdbcClient jdbc;

    AdminRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    long count() {
        return jdbc.sql("SELECT count(*) FROM users").query(Long.class).single();
    }

    List<UserResponse> list(int size, long offset) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM users ORDER BY username, id LIMIT :size OFFSET :offset")
                .param("size", size).param("offset", offset).query((row, index) -> read(row)).list();
    }

    List<LockedUser> lockUsers(UUID actor, UUID target) {
        return jdbc.sql("""
                SELECT id, role, is_active FROM users WHERE id = :actor OR id = :target ORDER BY id FOR UPDATE
                """).param("actor", actor).param("target", target)
                .query((row, index) -> new LockedUser(row.getObject("id", UUID.class),
                        UserAccount.Role.valueOf(row.getString("role")), row.getBoolean("is_active"))).list();
    }

    UserResponse setActive(UUID id, boolean active) {
        return jdbc.sql("UPDATE users SET is_active = :active, updated_at = statement_timestamp() WHERE id = :id RETURNING " + COLUMNS)
                .param("id", id).param("active", active).query((row, index) -> read(row)).single();
    }

    Optional<Long> lockQuota(UUID id) {
        return jdbc.sql("SELECT limit_bytes FROM storage_quotas WHERE user_id = :id FOR UPDATE")
                .param("id", id).query(Long.class).optional();
    }

    boolean fitsQuota(UUID id, long limit) {
        return jdbc.sql("""
                SELECT CAST(:limit AS numeric) >=
                    (SELECT COALESCE(sum(size_bytes), 0) FROM files WHERE owner_id = :id)
                    + (SELECT COALESCE(sum(reserved_bytes), 0) FROM upload_reservations WHERE owner_id = :id)
                """).param("limit", limit).param("id", id).query(Boolean.class).single();
    }

    void setQuota(UUID id, long limit) {
        jdbc.sql("UPDATE storage_quotas SET limit_bytes = :limit, updated_at = statement_timestamp() WHERE user_id = :id")
                .param("id", id).param("limit", limit).update();
    }

    void activity(UUID actor, UUID target, String action, String type) {
        jdbc.sql("""
                INSERT INTO activity_logs (id, user_id, action, resource_type, resource_id, created_at)
                VALUES (:id, :actor, :action, :type, :target, statement_timestamp())
                """).param("id", UUID.randomUUID()).param("actor", actor).param("action", action)
                .param("type", type).param("target", target).update();
    }

    private static UserResponse read(ResultSet row) throws SQLException {
        return new UserResponse(row.getObject("id", UUID.class), row.getString("username"), row.getString("email"),
                UserAccount.Role.valueOf(row.getString("role")), row.getBoolean("is_active"),
                row.getObject("created_at", OffsetDateTime.class).toInstant(),
                row.getObject("updated_at", OffsetDateTime.class).toInstant());
    }

    record UserResponse(UUID id, String username, String email, UserAccount.Role role, boolean isActive,
            Instant createdAt, Instant updatedAt) {}

    record LockedUser(UUID id, UserAccount.Role role, boolean active) {}
}
