package com.homecloud.activity;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ActivityService {
    private final ActivityRepository activity;

    ActivityService(ActivityRepository activity) {
        this.activity = activity;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page list(UUID owner, int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new IllegalArgumentException("Page must be nonnegative and size must be between 1 and 100.");
        }
        long count = activity.count(owner);
        return new Page(activity.list(owner, size, (long) page * size), page, size, count,
                count / size + (count % size == 0 ? 0 : 1));
    }

    public List<Entry> recent(UUID owner) {
        return activity.list(owner, 10, 0);
    }

    public record Entry(UUID id, String action, String resourceType, UUID resourceId, Instant createdAt,
            Map<String, Object> details) {}
    public record Page(List<Entry> items, int page, int size, long totalItems, long totalPages) {}
}
