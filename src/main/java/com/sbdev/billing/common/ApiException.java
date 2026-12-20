package com.sbdev.billing.common;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Business error rendered by {@link GlobalExceptionHandler} as an RFC 9457 {@code ProblemDetail}
 * with {@code code} plus any extra properties (e.g. {@code activeDeviceName}, {@code lastSeenAt}).
 */
public class ApiException extends RuntimeException {

    private final ErrorCode code;
    private final Map<String, Object> properties = new LinkedHashMap<>();

    public ApiException(ErrorCode code, String detail) {
        super(detail);
        this.code = code;
    }

    public ApiException(ErrorCode code, String detail, Throwable cause) {
        super(detail, cause);
        this.code = code;
    }

    /** Adds an extra ProblemDetail property; {@code null} values are skipped. */
    public ApiException with(String key, Object value) {
        if (value != null) {
            properties.put(key, value);
        }
        return this;
    }

    public ErrorCode code() {
        return code;
    }

    public Map<String, Object> properties() {
        return Collections.unmodifiableMap(properties);
    }
}
