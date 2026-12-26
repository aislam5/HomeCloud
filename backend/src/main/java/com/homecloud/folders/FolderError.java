package com.homecloud.folders;

import org.springframework.http.HttpStatus;

final class FolderError extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    private FolderError(HttpStatus status, String code, String message) {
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

    static FolderError invalid(String message) {
        return new FolderError(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", message);
    }

    static FolderError notFound() {
        return new FolderError(HttpStatus.NOT_FOUND, "FOLDER_NOT_FOUND", "Folder not found.");
    }

    static FolderError conflict(String code, String message) {
        return new FolderError(HttpStatus.CONFLICT, code, message);
    }
}
