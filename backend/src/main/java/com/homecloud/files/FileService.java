package com.homecloud.files;

import com.homecloud.folders.DirectoryName;
import com.homecloud.folders.FolderRepository;
import com.homecloud.storage.UploadStorage;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class FileService {
    private static final Logger LOG = LoggerFactory.getLogger(FileService.class);

    private final FileRepository files;
    private final FolderRepository directories;
    private final UploadStorage storage;
    private final TransactionTemplate transaction;

    FileService(FileRepository files, FolderRepository directories, UploadStorage storage,
            PlatformTransactionManager transactionManager) {
        this.files = files;
        this.directories = directories;
        this.storage = storage;
        this.transaction = new TransactionTemplate(transactionManager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    FileResponse upload(UUID owner, Upload upload) {
        if (!DirectoryName.valid(upload.name())) {
            throw FileError.invalid("Enter a valid file name of at most 255 characters.");
        }
        // A stripe can be shared by unrelated IDs. Select an unlocked ID before creating a reservation.
        for (int attempt = 0; attempt < 8; attempt++) {
            UUID key = UUID.randomUUID();
            try {
                var lease = storage.tryLock(key);
                if (lease.isPresent()) {
                    try (var held = lease.get()) {
                        return writeLocked(owner, key, upload);
                    }
                }
            } catch (UploadStorage.LimitExceeded failure) {
                throw FileError.tooLarge();
            } catch (UploadStorage.CapacityExceeded failure) {
                throw new FileError(HttpStatus.INSUFFICIENT_STORAGE, "DISK_FULL", "The storage volume is full.");
            } catch (IOException failure) {
                LOG.warn("File storage operation failed ({})", failure.getClass().getSimpleName());
                throw FileError.storageUnavailable();
            }
        }
        throw new FileError(HttpStatus.SERVICE_UNAVAILABLE, "STORAGE_BUSY", "File storage is busy. Retry the upload.");
    }

    private FileResponse writeLocked(UUID owner, UUID key, Upload upload) throws IOException {
        transaction.executeWithoutResult(status -> {
            checkDestination(owner, upload);
            if (!files.reserve(owner, key, upload.bound())) {
                throw new FileError(HttpStatus.FORBIDDEN, "QUOTA_EXCEEDED", "The upload exceeds your available quota.");
            }
        });
        try {
            long size = storage.stage(key, upload.bytes(), upload.bound());
            upload.validateEnd().run();
            storage.promote(key);
            return transaction.execute(status -> {
                checkDestination(owner, upload);
                return files.commitUpload(owner, upload.folder(), key, upload.name(), upload.mime(), size);
            });
        } catch (IOException | RuntimeException failure) {
            try {
                cleanup(owner, key);
            } catch (IOException | RuntimeException cleanupFailure) {
                LOG.warn("Upload cleanup will be retried ({})", cleanupFailure.getClass().getSimpleName());
            }
            throw failure;
        }
    }

    void cleanup(UUID owner, UUID key) throws IOException {
        // The lease is held by the caller. The owner lock resolves any uncertain final transaction outcome.
        boolean pending = Boolean.TRUE.equals(transaction.execute(status ->
                directories.lockOwner(owner) && files.markCleanup(owner, key)));
        if (pending) {
            storage.discard(key);
            transaction.executeWithoutResult(status -> {
                directories.lockOwner(owner);
                files.release(owner, key);
            });
        }
    }

    Download download(UUID owner, UUID id) {
        var file = files.find(owner, id).orElseThrow(() ->
                new FileError(HttpStatus.NOT_FOUND, "FILE_NOT_FOUND", "File not found."));
        try {
            UUID storageId = UUID.fromString(file.storageKey());
            if (!storageId.toString().equals(file.storageKey())) {
                throw FileError.storageUnavailable();
            }
            return new Download(file.response(), storage.open(storageId));
        } catch (IllegalArgumentException | IOException failure) {
            if (files.find(owner, id).isEmpty()) {
                throw new FileError(HttpStatus.NOT_FOUND, "FILE_NOT_FOUND", "File not found.");
            }
            LOG.warn("A committed file could not be opened ({})", failure.getClass().getSimpleName());
            throw FileError.storageUnavailable();
        }
    }

    private void checkDestination(UUID owner, Upload upload) {
        if (!directories.lockOwner(owner) || !files.active(owner)) {
            throw new FileError(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication is required.");
        }
        if (upload.folder() != null && !directories.containsFolder(owner, upload.folder())) {
            throw new FileError(HttpStatus.NOT_FOUND, "FOLDER_NOT_FOUND", "Folder not found.");
        }
        if (directories.nameTaken(owner, upload.folder(), upload.name(), null)) {
            throw new FileError(HttpStatus.CONFLICT, "NAME_TAKEN", "That name is already used in this directory.");
        }
    }

    record Upload(UUID folder, String name, String mime, long bound, InputStream bytes, Runnable validateEnd) {}
    record Download(FileResponse file, InputStream bytes) {}
}
