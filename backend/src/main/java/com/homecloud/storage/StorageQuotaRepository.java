package com.homecloud.storage;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StorageQuotaRepository extends JpaRepository<StorageQuota, UUID> {
}
