package com.homecloud.activity;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class ActivityRepository {
    private final JdbcClient jdbc;

    ActivityRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    long count(UUID owner) {
        return jdbc.sql("SELECT count(*) FROM activity_logs WHERE user_id = :owner")
                .param("owner", owner).query(Long.class).single();
    }

    List<ActivityService.Entry> list(UUID owner, int size, long offset) {
        // Select public columns explicitly. Historical JSON details can contain private values.
        return jdbc.sql("""
                SELECT id, action, resource_type, resource_id, created_at FROM activity_logs
                WHERE user_id = :owner ORDER BY created_at DESC, id DESC LIMIT :size OFFSET :offset
                """).param("owner", owner).param("size", size).param("offset", offset)
                .query((row, index) -> new ActivityService.Entry(row.getObject("id", UUID.class),
                        row.getString("action"), row.getString("resource_type"), row.getObject("resource_id", UUID.class),
                        row.getObject("created_at", OffsetDateTime.class).toInstant(), Map.of())).list();
    }
}
