package com.homecloud.users;

import com.homecloud.auth.AccountPrincipal;
import java.util.UUID;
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
@RequestMapping("/api/v1/admin/users")
class AdminController {
    private final AdminService users;

    AdminController(AdminService users) {
        this.users = users;
    }

    @GetMapping
    AdminService.Page list(@AuthenticationPrincipal AccountPrincipal actor,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return users.list(actor, page, size);
    }

    @PatchMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    AdminRepository.UserResponse setActive(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable String id, @RequestBody ObjectNode body) {
        JsonNode active = field(body, "isActive");
        if (!active.isBoolean()) {
            throw AdminError.invalid();
        }
        return users.setActive(actor, uuid(id), active.asBoolean());
    }

    @PatchMapping(path = "/{id}/quota", consumes = MediaType.APPLICATION_JSON_VALUE)
    AdminService.QuotaResponse setQuota(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable String id, @RequestBody ObjectNode body) {
        JsonNode limit = field(body, "limitBytes");
        if (!limit.isIntegralNumber() || !limit.canConvertToLong() || limit.asLong() < 0) {
            throw AdminError.invalid();
        }
        return users.setQuota(actor, uuid(id), limit.asLong());
    }

    private static JsonNode field(ObjectNode body, String name) {
        if (body == null || body.size() != 1 || body.get(name) == null) {
            throw AdminError.invalid();
        }
        return body.get(name);
    }

    private static UUID uuid(String value) {
        try {
            UUID id = UUID.fromString(value);
            if (id.toString().equalsIgnoreCase(value)) {
                return id;
            }
        } catch (IllegalArgumentException ignored) {
            // Use the same response for all malformed UUID spellings.
        }
        throw AdminError.invalid();
    }
}
