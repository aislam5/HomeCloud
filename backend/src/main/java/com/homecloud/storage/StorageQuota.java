package com.homecloud.storage;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "storage_quotas")
public class StorageQuota {
    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "limit_bytes", nullable = false)
    private long limitBytes;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected StorageQuota() {
    }

    public StorageQuota(UUID id, UUID userId, long limitBytes, Instant updatedAt) {
        this.id = id;
        this.userId = userId;
        this.limitBytes = limitBytes;
        this.updatedAt = updatedAt;
    }
}
