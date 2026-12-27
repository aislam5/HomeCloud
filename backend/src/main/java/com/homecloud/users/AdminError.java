package com.homecloud.users;

import org.springframework.http.HttpStatus;

class AdminError extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    AdminError(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    HttpStatus status() {
        return status;
    }

    String code() {
        return code;
    }

    static AdminError invalid() {
        return new AdminError(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Invalid administrator request.");
    }

    static AdminError missing() {
        return new AdminError(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found.");
    }
}
