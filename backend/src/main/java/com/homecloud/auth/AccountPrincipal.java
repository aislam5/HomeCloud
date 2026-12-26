package com.homecloud.auth;

import com.homecloud.users.UserAccount;
import java.io.Serializable;
import java.security.Principal;
import java.util.UUID;

public record AccountPrincipal(UUID id, String username, String email, UserAccount.Role role)
        implements Principal, Serializable {
    static AccountPrincipal from(UserAccount account) {
        return new AccountPrincipal(account.getId(), account.getUsername(), account.getEmail(), account.getRole());
    }

    @Override
    public String getName() {
        return username;
    }
}
