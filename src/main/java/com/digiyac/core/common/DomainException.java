package com.digiyac.core.common;

import org.springframework.http.HttpStatus;

/**
 * Base business/domain exception mapped cleanly to HTTP status codes by {@link GlobalExceptionHandler}.
 */
public class DomainException extends RuntimeException {

    private final HttpStatus status;

    public DomainException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public static DomainException notFound(String message) {
        return new DomainException(HttpStatus.NOT_FOUND, message);
    }

    public static DomainException conflict(String message) {
        return new DomainException(HttpStatus.CONFLICT, message);
    }

    public static DomainException forbidden(String message) {
        return new DomainException(HttpStatus.FORBIDDEN, message);
    }

    public static DomainException unauthorized(String message) {
        return new DomainException(HttpStatus.UNAUTHORIZED, message);
    }
}
