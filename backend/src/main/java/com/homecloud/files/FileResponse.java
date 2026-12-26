package com.homecloud.files;

import java.time.Instant;
import java.util.UUID;

record FileResponse(UUID id, String name, long sizeBytes, String mimeType, UUID folderId,
        Instant createdAt, Instant updatedAt) {}
