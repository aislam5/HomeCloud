package com.homecloud.files;

import com.homecloud.folders.DirectoryName;
import com.homecloud.folders.FolderRepository;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class FileMetadataService {
    private final FileMetadataRepository files;
    private final FolderRepository folders;

    FileMetadataService(FileMetadataRepository files, FolderRepository folders) {
        this.files = files;
        this.folders = folders;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Page list(UUID owner, UUID folder, int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw FileError.invalid("Page must be nonnegative and size must be between 1 and 100.");
        }
        requireFolder(owner, folder);
        long count = files.count(owner, folder);
        return new Page(files.list(owner, folder, size, (long) page * size), page, size, count,
                count / size + (count % size == 0 ? 0 : 1));
    }

    FileResponse get(UUID owner, UUID id) {
        return files.find(owner, id).orElseThrow(FileMetadataService::notFound);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    FileResponse update(UUID owner, UUID id, Changes changes) {
        if (changes.name() != null && !DirectoryName.valid(changes.name())) {
            throw FileError.invalid("Enter a valid file name of at most 255 characters.");
        }
        if (!folders.lockOwner(owner)) {
            throw notFound();
        }
        FileResponse current = get(owner, id);
        String name = changes.name() == null ? current.name() : changes.name();
        UUID destination = changes.folderSpecified() ? changes.folderId() : current.folderId();
        boolean renamed = !name.equals(current.name());
        boolean moved = !Objects.equals(destination, current.folderId());
        if (!renamed && !moved) {
            return current;
        }
        requireFolder(owner, destination);
        if (files.nameTaken(owner, destination, name, id)) {
            throw new FileError(HttpStatus.CONFLICT, "NAME_TAKEN", "That name is already used in this directory.");
        }
        FileResponse updated = files.update(owner, id, name, destination);
        if (renamed) {
            files.recordActivity(owner, id, "FILE_RENAMED");
        }
        if (moved) {
            files.recordActivity(owner, id, "FILE_MOVED");
        }
        return updated;
    }

    private void requireFolder(UUID owner, UUID folder) {
        if (folder != null && !folders.containsFolder(owner, folder)) {
            throw new FileError(HttpStatus.NOT_FOUND, "FOLDER_NOT_FOUND", "Folder not found.");
        }
    }

    private static FileError notFound() {
        return new FileError(HttpStatus.NOT_FOUND, "FILE_NOT_FOUND", "File not found.");
    }

    record Changes(String name, boolean folderSpecified, UUID folderId) {}
    record Page(List<FileResponse> items, int page, int size, long totalItems, long totalPages) {}
}
