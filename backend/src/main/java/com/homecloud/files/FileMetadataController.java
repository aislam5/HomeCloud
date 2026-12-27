package com.homecloud.files;

import com.homecloud.auth.AccountPrincipal;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@RestController
@RequestMapping("/api/v1/files")
class FileMetadataController {
    private final FileMetadataService files;

    FileMetadataController(FileMetadataService files) {
        this.files = files;
    }

    @GetMapping
    FileMetadataService.Page list(@AuthenticationPrincipal AccountPrincipal account,
            @RequestParam(required = false) String folderId, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return files.list(account.id(), folderId == null ? null : UploadRequest.uuid(folderId), page, size);
    }

    @GetMapping("/{id}")
    FileResponse get(@AuthenticationPrincipal AccountPrincipal account, @PathVariable String id) {
        return files.get(account.id(), UploadRequest.uuid(id));
    }

    @PatchMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    FileResponse update(@AuthenticationPrincipal AccountPrincipal account, @PathVariable String id,
            @RequestBody ObjectNode input) {
        if (input == null) {
            throw FileError.invalid("Supply a JSON object containing name or folderId.");
        }
        JsonNode name = input.get("name");
        JsonNode folder = input.get("folderId");
        int fields = (name == null ? 0 : 1) + (folder == null ? 0 : 1);
        if (fields == 0 || input.size() != fields) {
            throw FileError.invalid("Supply a name or folderId and omit unsupported fields.");
        }
        if (name != null && !name.isString() || folder != null && !folder.isNull() && !folder.isString()) {
            throw FileError.invalid("Use a string name and a UUID or null folderId.");
        }
        var changes = new FileMetadataService.Changes(name == null ? null : name.asString(), folder != null,
                folder == null || folder.isNull() ? null : UploadRequest.uuid(folder.asString()));
        return files.update(account.id(), UploadRequest.uuid(id), changes);
    }
}
