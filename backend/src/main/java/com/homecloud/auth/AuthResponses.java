package com.homecloud.auth;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = AuthController.class)
class AuthResponses {
    record ErrorBody(int status, String code, String message) {
    }

    @ExceptionHandler(AuthError.class)
    ResponseEntity<ErrorBody> authError(AuthError failure) {
        var response = ResponseEntity.status(failure.status).cacheControl(CacheControl.noStore());
        if (failure.status == HttpStatus.TOO_MANY_REQUESTS) {
            response.header(HttpHeaders.RETRY_AFTER, Long.toString(failure.retryAfterSeconds));
        }
        return response.body(new ErrorBody(failure.status.value(), failure.code, failure.getMessage()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorBody> invalidJson() {
        return authError(AuthError.invalid("Invalid JSON request."));
    }

    @ExceptionHandler(BadCredentialsException.class)
    ResponseEntity<ErrorBody> invalidCredentials() {
        return authError(new AuthError(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid username or password."));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<ErrorBody> constraintFailure(DataIntegrityViolationException failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof java.sql.SQLException sql && "23505".equals(sql.getSQLState())) {
                return authError(new AuthError(HttpStatus.CONFLICT, "ACCOUNT_EXISTS", "Username or email already in use."));
            }
        }
        throw failure;
    }

    static void writeUnauthorized(HttpServletResponse response) throws IOException {
        write(response, 401, "UNAUTHENTICATED", "Authentication required.");
    }

    static void writeForbidden(HttpServletResponse response) throws IOException {
        write(response, 403, "FORBIDDEN", "Request denied.");
    }

    private static void write(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"status\":%d,\"code\":\"%s\",\"message\":\"%s\"}".formatted(status, code, message));
    }
}
