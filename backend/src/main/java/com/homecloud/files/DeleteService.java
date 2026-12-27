package com.homecloud.files;

import com.homecloud.folders.FolderRepository;
import com.homecloud.storage.UploadStorage;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class DeleteService {
    private static final Logger LOG = LoggerFactory.getLogger(DeleteService.class);
    private final DeleteRepository deletes;
    private final FolderRepository directories;
    private final UploadStorage storage;
    private final TransactionTemplate transaction;

    DeleteService(DeleteRepository deletes, FolderRepository directories, UploadStorage storage,
            PlatformTransactionManager manager) {
        this.deletes = deletes;
        this.directories = directories;
        this.storage = storage;
        transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    void delete(UUID owner, UUID id) {
        var deletion = transaction.execute(status -> {
            directories.lockOwner(owner);
            var file = deletes.find(owner, id).orElseThrow(() ->
                    new FileError(HttpStatus.NOT_FOUND, "FILE_NOT_FOUND", "File not found."));
            deletes.request(file);
            return file;
        });
        if (!complete(deletion)) {
            throw new FileError(HttpStatus.SERVICE_UNAVAILABLE, "DELETE_PENDING",
                    "Deletion is pending and will be retried.");
        }
    }

    boolean complete(DeleteRepository.Deletion deletion) {
        try {
            UUID key = UUID.fromString(deletion.key());
            if (!key.toString().equals(deletion.key())) {
                throw new IOException("Invalid storage key for deletion.");
            }
            var lease = storage.tryLock(key);
            if (lease.isEmpty()) {
                deletes.defer(deletion);
                return false;
            }
            try (var held = lease.get()) {
                boolean pending = Boolean.TRUE.equals(transaction.execute(status -> {
                    directories.lockOwner(deletion.owner());
                    return deletes.pending(deletion);
                }));
                if (!pending) {
                    return true;
                }
                storage.discard(key);
                transaction.executeWithoutResult(status -> {
                    directories.lockOwner(deletion.owner());
                    if (deletes.pending(deletion)) {
                        deletes.finish(deletion);
                    }
                });
                return true;
            }
        } catch (IOException | RuntimeException failure) {
            deletes.defer(deletion);
            LOG.warn("File deletion will be retried ({})", failure.getClass().getSimpleName());
            return false;
        }
    }
}
