package com.homecloud.folders;

import com.homecloud.auth.AccountPrincipal;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@RestController
@RequestMapping("/api/v1/folders")
class FolderController {
    private final FolderService folders;

    FolderController(FolderService folders) {
        this.folders = folders;
    }

    @GetMapping
    FolderService.Page<FolderService.FolderResponse> list(@AuthenticationPrincipal AccountPrincipal account,
            @RequestParam(required = false) String parentId, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return folders.list(account.id(), parentId == null ? null : parseId(parentId), page, size);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<FolderService.FolderResponse> create(@AuthenticationPrincipal AccountPrincipal account,
            @RequestBody ObjectNode input) {
        var request = changes(input);
        if (request.name() == null) {
            throw FolderError.invalid("Folder name is required.");
        }
        var folder = folders.create(account.id(), request.name(), request.parentId());
        return ResponseEntity.created(URI.create("/api/v1/folders/" + folder.id())).body(folder);
    }

    @GetMapping("/{id}")
    FolderService.FolderResponse get(@AuthenticationPrincipal AccountPrincipal account, @PathVariable String id) {
        return folders.get(account.id(), parseId(id));
    }

    @GetMapping("/{id}/contents")
    FolderService.Page<FolderService.ContentResponse> contents(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable String id, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return folders.contents(account.id(), parseId(id), page, size);
    }

    @PatchMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    FolderService.FolderResponse update(@AuthenticationPrincipal AccountPrincipal account,
            @PathVariable String id, @RequestBody ObjectNode input) {
        return folders.update(account.id(), parseId(id), changes(input));
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(@AuthenticationPrincipal AccountPrincipal account, @PathVariable String id) {
        folders.delete(account.id(), parseId(id));
        return ResponseEntity.noContent().build();
    }

    private static FolderService.Changes changes(ObjectNode input) {
        JsonNode name = input.get("name");
        JsonNode parent = input.get("parentId");
        int expectedFields = (name == null ? 0 : 1) + (parent == null ? 0 : 1);
        if (expectedFields == 0 || input.size() != expectedFields) {
            throw FolderError.invalid("Supply a name or parentId and omit unsupported fields.");
        }
        if (name != null && !name.isString() || parent != null && !parent.isNull() && !parent.isString()) {
            throw FolderError.invalid("Use a string name and a UUID or null parentId.");
        }
        return new FolderService.Changes(name == null ? null : name.asString(), parent != null,
                parent == null || parent.isNull() ? null : parseId(parent.asString()));
    }

    private static UUID parseId(String value) {
        try {
            UUID id = UUID.fromString(value);
            if (id.toString().equalsIgnoreCase(value)) {
                return id;
            }
        } catch (IllegalArgumentException ignored) {
            // Return the same error for all malformed UUID spellings.
        }
        throw FolderError.invalid("Enter a valid folder ID.");
    }
}
