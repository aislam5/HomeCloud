package com.homecloud.dashboard;

import com.homecloud.activity.ActivityService;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class DashboardService {
    private final DashboardRepository dashboard;
    private final ActivityService activity;

    DashboardService(DashboardRepository dashboard, ActivityService activity) {
        this.dashboard = dashboard;
        this.activity = activity;
    }

    Usage usage(UUID owner) {
        return dashboard.usage(owner);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Summary summary(UUID owner) {
        Usage usage = dashboard.usage(owner);
        return new Summary(dashboard.fileCount(owner), dashboard.folderCount(owner), usage.usedBytes(),
                usage.limitBytes(), activity.recent(owner));
    }

    record Usage(long usedBytes, long limitBytes) {}
    record Summary(long fileCount, long folderCount, long usedBytes, long limitBytes,
            List<ActivityService.Entry> recentActivity) {}
}
