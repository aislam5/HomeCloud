package com.homecloud.files;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = {FileController.class, FileMetadataController.class})
class FileResponses {
    private static final Logger LOG = LoggerFactory.getLogger(FileResponses.class);

    @ExceptionHandler(FileError.class)
    ResponseEntity<ErrorBody> error(FileError failure) {
        return ResponseEntity.status(failure.status())
                .body(new ErrorBody(failure.status().value(), failure.code(), failure.getMessage()));
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<ErrorBody> persistenceFailure(RuntimeException failure) {
        LOG.warn("File metadata operation failed ({})", failure.getClass().getSimpleName());
        return error(FileError.storageUnavailable());
    }

    record ErrorBody(int status, String code, String message) {}

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ErrorBody> invalidRequest() {
        return error(FileError.invalid("Invalid file request."));
    }
}
