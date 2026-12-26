package com.homecloud.storage;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;
import java.util.UUID;

public interface UploadStorage {
    Optional<Lease> tryLock(UUID key) throws IOException;

    long stage(UUID key, InputStream input, long maxBytes) throws IOException;

    void promote(UUID key) throws IOException;

    InputStream open(UUID key) throws IOException;

    void discard(UUID key) throws IOException;

    interface Lease extends Closeable {}

    final class LimitExceeded extends IOException {
        public LimitExceeded() {
            super("The upload exceeded its byte reservation.");
        }
    }

    final class CapacityExceeded extends IOException {
        public CapacityExceeded() {
            super("The storage volume has insufficient usable space.");
        }

        public CapacityExceeded(IOException cause) {
            super("The storage volume has insufficient usable space.", cause);
        }
    }
}
