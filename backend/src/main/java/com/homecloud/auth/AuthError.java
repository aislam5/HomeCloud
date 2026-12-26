package com.homecloud.auth;

import org.springframework.http.HttpStatus;

final class AuthError extends RuntimeException {
    final HttpStatus status;
    final String code;

    AuthError(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    static AuthError invalid(String message) {
        return new AuthError(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", message);
    }

    static AuthError unauthenticated() {
        return new AuthError(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication required.");
    }
}
