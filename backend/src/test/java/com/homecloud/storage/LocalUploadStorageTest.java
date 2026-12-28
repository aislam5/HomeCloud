package com.homecloud.storage;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalUploadStorageTest {
    @TempDir
    Path root;

    @BeforeEach
    void prepareServiceOwnedDirectory() throws IOException {
        var serviceAccount = root.getFileSystem().getUserPrincipalLookupService()
                .lookupPrincipalByName(System.getProperty("user.name"));
        // Elevated Windows runners can give newly created directories to Administrators.
        // The provider requires its dedicated root to belong to the service account.
        if (!Files.getOwner(root).equals(serviceAccount)) {
            Files.setOwner(root, serviceAccount);
        }
    }

    @Test
    void stagesAndPromotesTheBytesThenDiscardsIdempotently() throws IOException {
        LocalUploadStorage storage = new LocalUploadStorage(root.toString(), 0);
        UUID key = UUID.randomUUID();
        byte[] bytes = { 2, 0, 4, 7 };

        try (UploadStorage.Lease lease = storage.tryLock(key).orElseThrow()) {
            assertEquals(bytes.length, storage.stage(key, new ByteArrayInputStream(bytes), bytes.length));
            assertThrows(NoSuchFileException.class, () -> storage.open(key));
            storage.promote(key);
            try (var download = storage.open(key)) {
                assertArrayEquals(bytes, download.readAllBytes());
            }
            storage.discard(key);
            storage.discard(key);
            assertThrows(NoSuchFileException.class, () -> storage.open(key));
        }
    }

    @Test
    void rejectsByteAndCapacityLimitsWithoutPublishingAnObject() throws IOException {
        LocalUploadStorage storage = new LocalUploadStorage(root.toString(), 0);
        UUID key = UUID.randomUUID();

        try (UploadStorage.Lease lease = storage.tryLock(key).orElseThrow()) {
            assertThrows(UploadStorage.LimitExceeded.class,
                    () -> storage.stage(key, new ByteArrayInputStream(new byte[2]), 1));
            assertThrows(NoSuchFileException.class, () -> storage.open(key));
            storage.discard(key);
        }

        LocalUploadStorage fullStorage = new LocalUploadStorage(root.toString(), Long.MAX_VALUE);
        try (UploadStorage.Lease lease = fullStorage.tryLock(key).orElseThrow()) {
            assertThrows(UploadStorage.CapacityExceeded.class,
                    () -> fullStorage.stage(key, new ByteArrayInputStream(new byte[1]), 1));
            assertThrows(NoSuchFileException.class, () -> fullStorage.open(key));
            fullStorage.discard(key);
        }
    }

    @Test
    void restrictsRootAndUploadPermissionsBeforeWriting() throws IOException {
        LocalUploadStorage storage = new LocalUploadStorage(root.toString(), 0);
        UUID key = UUID.randomUUID();
        try (var lease = storage.tryLock(key).orElseThrow()) {
            storage.stage(key, new ByteArrayInputStream(new byte[] {1}), 1);
            assertPrivate(root, true);
            assertPrivate(root.resolve("stage-" + key), false);
            storage.promote(key);
            assertPrivate(root.resolve("object-" + key), false);
        }
    }

    private static void assertPrivate(Path path, boolean directory) throws IOException {
        var posix = Files.getFileAttributeView(path, PosixFileAttributeView.class);
        if (posix != null) {
            assertEquals(PosixFilePermissions.fromString(directory ? "rwx------" : "rw-------"),
                    posix.readAttributes().permissions());
        } else {
            var acl = Files.getFileAttributeView(path, AclFileAttributeView.class);
            var serviceAccount = path.getFileSystem().getUserPrincipalLookupService()
                    .lookupPrincipalByName(System.getProperty("user.name"));
            assertFalse(acl.getAcl().isEmpty());
            assertTrue(acl.getAcl().stream().allMatch(entry -> entry.type() == AclEntryType.ALLOW
                    && entry.principal().equals(serviceAccount)));
        }
    }

    @Test
    void excludesOtherWorkersAndReusesThePermanentStripeAfterRelease() throws IOException {
        LocalUploadStorage first = new LocalUploadStorage(root.toString(), 0);
        LocalUploadStorage second = new LocalUploadStorage(root.toString(), 0);
        UUID key = UUID.randomUUID();

        try (UploadStorage.Lease lease = first.tryLock(key).orElseThrow()) {
            assertFalse(second.tryLock(key).isPresent());
        }
        try (UploadStorage.Lease lease = second.tryLock(key).orElseThrow();
                var entries = Files.list(root)) {
            assertEquals(1, entries.count());
        }
    }
}
