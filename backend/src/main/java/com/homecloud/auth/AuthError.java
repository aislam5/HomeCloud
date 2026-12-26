package com.homecloud.auth;

import org.springframework.http.HttpStatus;

final class AuthError extends RuntimeException {
    final HttpStatus status;
    final String code;
    final long retryAfterSeconds;

    AuthError(HttpStatus status, String code, String message) {
        this(status, code, message, 0);
    }

    private AuthError(HttpStatus status, String code, String message, long retryAfterSeconds) {
        super(message);
        this.status = status;
        this.code = code;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    static AuthError rateLimited(long retryAfterSeconds) {
        return new AuthError(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                "Too many requests. Try again shortly.", retryAfterSeconds);
    }

    static AuthError invalid(String message) {
        return new AuthError(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", message);
    }

    static AuthError unauthenticated() {
        return new AuthError(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication required.");
    }
}
