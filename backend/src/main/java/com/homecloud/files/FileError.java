package com.homecloud.files;

import org.springframework.http.HttpStatus;

final class FileError extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    FileError(HttpStatus status, String code, String message) {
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

    static FileError invalid(String message) {
        return new FileError(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", message);
    }

    static FileError tooLarge() {
        return new FileError(HttpStatus.CONTENT_TOO_LARGE, "UPLOAD_TOO_LARGE", "The upload exceeds its byte limit.");
    }

    static FileError storageUnavailable() {
        return new FileError(HttpStatus.INTERNAL_SERVER_ERROR, "STORAGE_ERROR", "File storage is unavailable.");
    }
}
