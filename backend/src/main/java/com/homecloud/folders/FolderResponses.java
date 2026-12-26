package com.homecloud.folders;

import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(assignableTypes = FolderController.class)
class FolderResponses {
    @ExceptionHandler(FolderError.class)
    ResponseEntity<ErrorBody> error(FolderError failure) {
        return ResponseEntity.status(failure.status()).body(
                new ErrorBody(failure.status().value(), failure.code(), failure.getMessage()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ErrorBody> invalidRequest() {
        return error(FolderError.invalid("Invalid folder request."));
    }

    record ErrorBody(int status, String code, String message) {}
}
