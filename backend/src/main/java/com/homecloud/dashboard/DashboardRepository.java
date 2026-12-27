package com.homecloud.dashboard;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class DashboardRepository {
    private final JdbcClient jdbc;

    DashboardRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    DashboardService.Usage usage(UUID owner) {
        return jdbc.sql("""
                SELECT q.limit_bytes, (SELECT COALESCE(sum(size_bytes), 0) FROM files WHERE owner_id = :owner) AS used
                FROM storage_quotas q WHERE q.user_id = :owner
                """).param("owner", owner).query((row, index) ->
                        new DashboardService.Usage(row.getLong("used"), row.getLong("limit_bytes"))).single();
    }

    long fileCount(UUID owner) {
        return jdbc.sql("""
                SELECT count(*) FROM files WHERE owner_id = :owner
                    AND NOT EXISTS (SELECT 1 FROM file_deletions WHERE file_id = files.id)
                """).param("owner", owner).query(Long.class).single();
    }

    long folderCount(UUID owner) {
        return jdbc.sql("SELECT count(*) FROM folders WHERE owner_id = :owner")
                .param("owner", owner).query(Long.class).single();
    }
}
