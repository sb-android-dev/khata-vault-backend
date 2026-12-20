package com.sbdev.billing.common;

import org.springframework.http.HttpStatus;

/**
 * Stable machine-readable error codes. Serialized as the {@code code} property of every RFC 9457
 * {@code ProblemDetail}. The mobile app switches on these values: never rename one.
 */
public enum ErrorCode {

    // ---- Contract codes (mongodb-drift-schema-specification.md §4) ----
    DEVICE_REVOKED(HttpStatus.UNAUTHORIZED, "Device revoked"),
    DEVICE_LIMIT_REACHED(HttpStatus.CONFLICT, "Device limit reached"),
    SYNC_RESET_REQUIRED(HttpStatus.CONFLICT, "Sync reset required"),
    PERIOD_LOCKED(HttpStatus.CONFLICT, "Period locked"),
    INVALID_STATE_TRANSITION(HttpStatus.CONFLICT, "Invalid state transition"),
    DUPLICATE_SERIES_PREFIX(HttpStatus.CONFLICT, "Duplicate series prefix"),
    INVALID_RULE_46_PREFIX(HttpStatus.UNPROCESSABLE_CONTENT, "Invalid Rule 46 prefix"),
    INVALID_GSTIN(HttpStatus.UNPROCESSABLE_CONTENT, "Invalid GSTIN"),
    CALCULATION_MISMATCH(HttpStatus.UNPROCESSABLE_CONTENT, "Calculation mismatch"),
    GSTIN_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "GSTIN lookup rate limited"),

    // ---- Generic codes ----
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "Validation failed"),
    BAD_REQUEST(HttpStatus.BAD_REQUEST, "Bad request"),
    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED, "Unauthenticated"),
    FORBIDDEN(HttpStatus.FORBIDDEN, "Forbidden"),
    NOT_FOUND(HttpStatus.NOT_FOUND, "Not found"),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "Method not allowed"),
    DUPLICATE_KEY(HttpStatus.CONFLICT, "Duplicate key"),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported media type"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Internal server error");

    private final HttpStatus status;
    private final String title;

    ErrorCode(HttpStatus status, String title) {
        this.status = status;
        this.title = title;
    }

    public HttpStatus status() {
        return status;
    }

    public String title() {
        return title;
    }

    /** Best generic code for a status produced by Spring MVC itself (404, 405, 415, ...). */
    public static ErrorCode forStatus(int status) {
        return switch (status) {
            case 400 -> BAD_REQUEST;
            case 401 -> UNAUTHENTICATED;
            case 403 -> FORBIDDEN;
            case 404 -> NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            case 409 -> DUPLICATE_KEY;
            case 415 -> UNSUPPORTED_MEDIA_TYPE;
            default -> status >= 500 ? INTERNAL_ERROR : BAD_REQUEST;
        };
    }
}
