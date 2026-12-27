package com.homecloud.users;

import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(assignableTypes = AdminController.class)
class AdminResponses {
    @ExceptionHandler(AdminError.class)
    ResponseEntity<ErrorBody> error(AdminError failure) {
        return ResponseEntity.status(failure.status()).body(
                new ErrorBody(failure.status().value(), failure.code(), failure.getMessage()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ErrorBody> invalid() {
        return error(AdminError.invalid());
    }

    record ErrorBody(int status, String code, String message) {}
}
