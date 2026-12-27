package com.homecloud.folders;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class FolderService {
    private final FolderRepository folders;

    FolderService(FolderRepository folders) {
        this.folders = folders;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Page<FolderResponse> list(UUID owner, UUID parent, int page, int size) {
        validatePage(page, size);
        requireParent(owner, parent);
        long count = folders.countFolders(owner, parent);
        var items = folders.listFolders(owner, parent, size, (long) page * size).stream()
                .map(FolderResponse::from).toList();
        return new Page<>(items, page, size, count);
    }

    FolderResponse get(UUID owner, UUID id) {
        return FolderResponse.from(requireFolder(owner, id));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Page<ContentResponse> contents(UUID owner, UUID id, int page, int size) {
        validatePage(page, size);
        requireFolder(owner, id);
        long count = folders.countContents(owner, id);
        var items = folders.listContents(owner, id, size, (long) page * size).stream()
                .map(row -> new ContentResponse(row.id(), row.name(), row.type(), row.createdAt(), row.updatedAt(),
                        row.sizeBytes(), row.mimeType())).toList();
        return new Page<>(items, page, size, count);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    FolderResponse create(UUID owner, String name, UUID parent) {
        validateName(name);
        lockOwner(owner);
        requireDestination(owner, parent, null);
        requireAvailableName(owner, parent, name, null);
        var folder = folders.insert(owner, parent, name);
        folders.recordActivity(owner, folder.id(), "FOLDER_CREATED");
        return FolderResponse.from(folder);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    FolderResponse update(UUID owner, UUID id, Changes changes) {
        if (changes.name() != null) {
            validateName(changes.name());
        }
        lockOwner(owner);
        var current = requireFolder(owner, id);
        UUID parent = changes.parentSpecified() ? changes.parentId() : current.parentId();
        String name = changes.name() == null ? current.name() : changes.name();
        if (Objects.equals(parent, current.parentId()) && name.equals(current.name())) {
            return FolderResponse.from(current);
        }
        if (!Objects.equals(parent, current.parentId()) && parent != null) {
            requireDestination(owner, parent, id);
        }
        requireAvailableName(owner, parent, name, id);
        var folder = folders.update(owner, id, parent, name);
        if (!name.equals(current.name())) {
            folders.recordActivity(owner, id, "FOLDER_RENAMED");
        }
        if (!Objects.equals(parent, current.parentId())) {
            folders.recordActivity(owner, id, "FOLDER_MOVED");
        }
        return FolderResponse.from(folder);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    void delete(UUID owner, UUID id) {
        lockOwner(owner);
        requireFolder(owner, id);
        if (folders.hasContents(owner, id)) {
            throw FolderError.conflict("FOLDER_NOT_EMPTY", "The folder must be empty before it can be deleted.");
        }
        folders.delete(owner, id);
        folders.recordActivity(owner, id, "FOLDER_DELETED");
    }

    private void lockOwner(UUID owner) {
        if (!folders.lockOwner(owner)) {
            throw FolderError.notFound();
        }
    }

    private FolderRepository.FolderRow requireFolder(UUID owner, UUID id) {
        return folders.find(owner, id).orElseThrow(FolderError::notFound);
    }

    private void requireParent(UUID owner, UUID parent) {
        if (parent != null) {
            requireFolder(owner, parent);
        }
    }

    private void requireDestination(UUID owner, UUID parent, UUID moving) {
        if (parent != null) {
            requireFolder(owner, parent);
            if (folders.invalidAncestorChain(owner, parent, moving)) {
                throw FolderError.conflict("FOLDER_CYCLE", "The folder cannot use that destination.");
            }
        }
    }

    private void requireAvailableName(UUID owner, UUID parent, String name, UUID except) {
        if (folders.nameTaken(owner, parent, name, except)) {
            throw FolderError.conflict("NAME_TAKEN", "That name is already used in this directory.");
        }
    }

    private static void validatePage(int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw FolderError.invalid("Page must be nonnegative and size must be between 1 and 100.");
        }
    }

    private static void validateName(String name) {
        if (!DirectoryName.valid(name)) {
            throw FolderError.invalid("Enter a valid folder name of at most 255 characters.");
        }
    }

    record Changes(String name, boolean parentSpecified, UUID parentId) {}

    record FolderResponse(UUID id, String name, UUID parentId, Instant createdAt, Instant updatedAt) {
        static FolderResponse from(FolderRepository.FolderRow row) {
            return new FolderResponse(row.id(), row.name(), row.parentId(), row.createdAt(), row.updatedAt());
        }
    }

    record ContentResponse(UUID id, String name, String type, Instant createdAt, Instant updatedAt,
            Long sizeBytes, String mimeType) {}

    record Page<T>(List<T> items, int page, int size, long totalItems, long totalPages) {
        Page(List<T> items, int page, int size, long totalItems) {
            this(items, page, size, totalItems, totalItems / size + (totalItems % size == 0 ? 0 : 1));
        }
    }
}
