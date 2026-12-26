package com.homecloud.auth;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

final class AccountInput {
    private static final Pattern USERNAME = Pattern.compile("[a-z0-9][a-z0-9._-]{2,49}");
    private static final Pattern EMAIL = Pattern.compile(
            "[a-z0-9!#$%&'*+/=?^_`{|}~-]+(?:\\.[a-z0-9!#$%&'*+/=?^_`{|}~-]+)*@"
            + "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+");

    private AccountInput() {
    }

    static String username(String value) {
        String normalized = canonical(value);
        if (!USERNAME.matcher(normalized).matches()) {
            throw AuthError.invalid("Enter a valid username.");
        }
        return normalized;
    }

    static String email(String value) {
        String normalized = canonical(value);
        if (normalized.length() > 255 || normalized.indexOf('@') > 64 || !EMAIL.matcher(normalized).matches()) {
            throw AuthError.invalid("Enter a valid email address.");
        }
        return normalized;
    }

    static String password(String value) {
        if (value == null || value.length() > 72 || value.codePointCount(0, value.length()) < 12
                || !StandardCharsets.UTF_8.newEncoder().canEncode(value)
                || value.getBytes(StandardCharsets.UTF_8).length > 72 || value.indexOf(0) >= 0) {
            throw AuthError.invalid("Password must contain at least 12 characters and at most 72 UTF-8 bytes.");
        }
        return value;
    }

    private static String canonical(String value) {
        return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
    }
}
