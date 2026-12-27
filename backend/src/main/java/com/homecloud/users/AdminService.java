package com.homecloud.users;

import com.homecloud.auth.AccountPrincipal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class AdminService {
    private final AdminRepository users;

    AdminService(AdminRepository users) {
        this.users = users;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Page list(AccountPrincipal actor, int page, int size) {
        requireAdmin(actor);
        if (page < 0 || size < 1 || size > 100) {
            throw AdminError.invalid();
        }
        long count = users.count();
        return new Page(users.list(size, (long) page * size), page, size, count,
                count / size + (count % size == 0 ? 0 : 1));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    AdminRepository.UserResponse setActive(AccountPrincipal actor, UUID id, boolean active) {
        requireAdmin(actor);
        lockAccounts(actor, id);
        if (!active && actor.id().equals(id)) {
            throw new AdminError(HttpStatus.CONFLICT, "SELF_DEACTIVATION",
                    "An administrator cannot deactivate their own account.");
        }
        var result = users.setActive(id, active);
        users.activity(actor.id(), id, active ? "USER_ACTIVATED" : "USER_DEACTIVATED", "USER");
        return result;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    QuotaResponse setQuota(AccountPrincipal actor, UUID id, long limit) {
        requireAdmin(actor);
        if (limit < 0) {
            throw AdminError.invalid();
        }
        lockAccounts(actor, id);
        if (users.lockQuota(id).isEmpty()) {
            throw AdminError.missing();
        }
        if (!users.fitsQuota(id, limit)) {
            throw new AdminError(HttpStatus.CONFLICT, "QUOTA_IN_USE", "The quota is below committed usage and upload reservations.");
        }
        users.setQuota(id, limit);
        users.activity(actor.id(), id, "QUOTA_UPDATED", "QUOTA");
        return new QuotaResponse(limit);
    }

    private static void requireAdmin(AccountPrincipal actor) {
        if (actor == null || actor.role() != UserAccount.Role.ADMIN) {
            throw new AdminError(HttpStatus.FORBIDDEN, "FORBIDDEN", "Administrator access is required.");
        }
    }

    private void lockAccounts(AccountPrincipal actor, UUID target) {
        var locked = users.lockUsers(actor.id(), target);
        boolean authorized = locked.stream().anyMatch(user -> user.id().equals(actor.id())
                && user.active() && user.role() == UserAccount.Role.ADMIN);
        if (!authorized) {
            throw new AdminError(HttpStatus.FORBIDDEN, "FORBIDDEN", "Administrator access is required.");
        }
        if (locked.stream().noneMatch(user -> user.id().equals(target))) {
            throw AdminError.missing();
        }
    }

    record Page(List<AdminRepository.UserResponse> items, int page, int size, long totalItems, long totalPages) {}
    record QuotaResponse(long limitBytes) {}
}
