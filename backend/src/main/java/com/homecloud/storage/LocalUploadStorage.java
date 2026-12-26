package com.homecloud.storage;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.WRITE;

@Component
class LocalUploadStorage implements UploadStorage {
    private static final int BUFFER_BYTES = 256 * 1024;
    private static final int LOCK_STRIPES = 4096;
    private static final ReentrantLock LOCAL_CAPACITY_LOCK = new ReentrantLock();
    private static final Set<Path> LOCAL_STRIPES = ConcurrentHashMap.newKeySet();

    private final Path root;
    private final long reserveBytes;

    LocalUploadStorage(@Value("${homecloud.storage.root:storage}") String root,
            @Value("${homecloud.storage.reserve-bytes:67108864}") long reserveBytes) {
        if (reserveBytes < 0) {
            throw new IllegalArgumentException("The storage free-space reserve must be nonnegative.");
        }
        this.root = Path.of(root).toAbsolutePath().normalize();
        this.reserveBytes = reserveBytes;
    }

    @Override
    public Optional<Lease> tryLock(UUID key) throws IOException {
        ensureRoot();
        // Permanent stripes bound the number of lock files and avoid replacing an open lock inode.
        int stripe = Math.floorMod(key.hashCode(), LOCK_STRIPES);
        Path lockPath = root.toRealPath().resolve("lock-" + stripe);
        // Do not open and close a second channel for a lock held elsewhere in this JVM.
        // Some platforms release every process lock on the underlying file when a channel closes.
        if (!LOCAL_STRIPES.add(lockPath)) {
            return Optional.empty();
        }
        boolean acquired = false;
        try {
            FileChannel channel = FileChannel.open(lockPath, CREATE, WRITE, NOFOLLOW_LINKS);
            try {
                if (channel.tryLock() != null) {
                    acquired = true;
                    AtomicBoolean closed = new AtomicBoolean();
                    return Optional.of(() -> {
                        if (closed.compareAndSet(false, true)) {
                            try {
                                channel.close();
                            } finally {
                                LOCAL_STRIPES.remove(lockPath);
                            }
                        }
                    });
                }
            } catch (OverlappingFileLockException busy) {
                // This JVM already holds the stripe via another filesystem path.
            } catch (IOException | RuntimeException failure) {
                try {
                    channel.close();
                } catch (IOException suppressed) {
                    failure.addSuppressed(suppressed);
                }
                throw failure;
            }
            channel.close();
            return Optional.empty();
        } finally {
            if (!acquired) {
                LOCAL_STRIPES.remove(lockPath);
            }
        }
    }
    @Override
    public long stage(UUID key, InputStream input, long maxBytes) throws IOException {
        if (maxBytes < 0) {
            throw new IllegalArgumentException("The byte reservation must be nonnegative.");
        }
        ensureRoot();
        FileStore volume = Files.getFileStore(root);
        byte[] bytes = new byte[BUFFER_BYTES];
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        long size = 0;
        try (FileChannel file = FileChannel.open(staged(key), CREATE_NEW, WRITE, NOFOLLOW_LINKS)) {
            for (;;) {
                long remaining = maxBytes - size;
                int readSize = remaining < bytes.length ? (int) remaining + 1 : bytes.length;
                int count = input.read(bytes, 0, readSize);
                if (count < 0) {
                    break;
                }
                if (count > remaining) {
                    throw new LimitExceeded();
                }
                buffer.clear().limit(count);
                writeChunk(file, volume, buffer);
                size += count;
            }
            file.force(true);
        }
        return size;
    }

    private void writeChunk(FileChannel file, FileStore volume, ByteBuffer bytes)
            throws IOException {
        // Make the check and write indivisible among application writers on this storage root.
        // Other programs may consume space independently, so a write can still fail.
        LOCAL_CAPACITY_LOCK.lock();
        try (FileChannel capacity = FileChannel.open(root.resolve("capacity-lock"), CREATE, WRITE, NOFOLLOW_LINKS);
                FileLock ignored = capacity.lock()) {
            int count = bytes.remaining();
            if (volume.getUsableSpace() - reserveBytes < count) {
                throw new CapacityExceeded();
            }
            try {
                while (bytes.hasRemaining()) {
                    file.write(bytes);
                }
            } catch (IOException failure) {
                try {
                    if (volume.getUsableSpace() - reserveBytes < bytes.remaining()) {
                        throw new CapacityExceeded(failure);
                    }
                } catch (CapacityExceeded full) {
                    throw full;
                } catch (IOException checkFailure) {
                    failure.addSuppressed(checkFailure);
                }
                throw failure;
            }
        } finally {
            LOCAL_CAPACITY_LOCK.unlock();
        }
    }

    @Override
    public void promote(UUID key) throws IOException {
        if (!Files.isRegularFile(staged(key), NOFOLLOW_LINKS) || Files.exists(object(key), NOFOLLOW_LINKS)) {
            throw new IOException("The staged upload cannot be promoted.");
        }
        Files.move(staged(key), object(key), ATOMIC_MOVE);
    }

    @Override
    public InputStream open(UUID key) throws IOException {
        return Channels.newInputStream(FileChannel.open(object(key), READ, NOFOLLOW_LINKS));
    }

    @Override
    public void discard(UUID key) throws IOException {
        try {
            Files.deleteIfExists(staged(key));
        } catch (IOException failure) {
            try {
                Files.deleteIfExists(object(key));
            } catch (IOException suppressed) {
                failure.addSuppressed(suppressed);
            }
            throw failure;
        }
        Files.deleteIfExists(object(key));
    }

    private void ensureRoot() throws IOException {
        Files.createDirectories(root);
        if (!Files.isDirectory(root, NOFOLLOW_LINKS)) {
            throw new IOException("The configured storage root must be a directory.");
        }
    }

    private Path staged(UUID key) {
        return root.resolve("stage-" + key);
    }

    private Path object(UUID key) {
        return root.resolve("object-" + key);
    }
}
