package com.sbdev.billing.common;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

import jakarta.validation.ConstraintViolationException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Renders every error as RFC 9457 {@link ProblemDetail} with a consistent {@code code} property.
 * Spring MVC's own exceptions (404, 405, 415, unreadable body, ...) are handled by the superclass
 * and decorated in {@link #handleExceptionInternal}.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    public static final String CODE_PROPERTY = "code";
    public static final String ERRORS_PROPERTY = "errors";

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** One field-level validation failure. */
    public record FieldViolation(String field, String message) {
    }

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ProblemDetail> handleApi(ApiException ex) {
        ProblemDetail pd = problem(ex.code(), ex.getMessage());
        ex.properties().forEach(pd::setProperty);
        return ResponseEntity.status(ex.code().status()).body(pd);
    }

    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<ProblemDetail> handleDuplicateKey(DuplicateKeyException ex) {
        log.debug("Duplicate key", ex);
        ProblemDetail pd = problem(ErrorCode.DUPLICATE_KEY, "A record with the same unique key already exists.");
        return ResponseEntity.status(ErrorCode.DUPLICATE_KEY.status()).body(pd);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ProblemDetail> handleConstraintViolation(ConstraintViolationException ex) {
        List<FieldViolation> errors = ex.getConstraintViolations().stream()
                .map(v -> new FieldViolation(v.getPropertyPath().toString(), v.getMessage()))
                .sorted(Comparator.comparing(FieldViolation::field))
                .toList();
        ProblemDetail pd = problem(ErrorCode.VALIDATION_FAILED, "Request validation failed.");
        pd.setProperty(ERRORS_PROPERTY, errors);
        return ResponseEntity.status(ErrorCode.VALIDATION_FAILED.status()).body(pd);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleUnexpected(Exception ex) {
        log.error("Unhandled exception", ex);
        ProblemDetail pd = problem(ErrorCode.INTERNAL_ERROR, "An unexpected error occurred.");
        return ResponseEntity.status(ErrorCode.INTERNAL_ERROR.status()).body(pd);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldViolation> errors = ex.getBindingResult().getAllErrors().stream()
                .map(e -> new FieldViolation(
                        e instanceof FieldError fe ? fe.getField() : e.getObjectName(),
                        e.getDefaultMessage()))
                .sorted(Comparator.comparing(FieldViolation::field))
                .toList();
        ProblemDetail pd = problem(ErrorCode.VALIDATION_FAILED, "Request validation failed.");
        pd.setProperty(ERRORS_PROPERTY, errors);
        return ResponseEntity.status(ErrorCode.VALIDATION_FAILED.status()).headers(headers).body(pd);
    }

    /**
     * Adds {@code code} to ProblemDetails built by Spring MVC for its own exceptions. The body is
     * decorated after {@code super} runs because for some exceptions (e.g. 405) the superclass
     * receives a {@code null} body and only creates the ProblemDetail itself.
     */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        ResponseEntity<Object> response = super.handleExceptionInternal(ex, body, headers, statusCode, request);
        if (response != null && response.getBody() instanceof ProblemDetail pd) {
            Map<String, Object> props = pd.getProperties();
            if (props == null || !props.containsKey(CODE_PROPERTY)) {
                pd.setProperty(CODE_PROPERTY, ErrorCode.forStatus(statusCode.value()).name());
            }
        }
        return response;
    }

    private static ProblemDetail problem(ErrorCode code, String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(code.status(), detail);
        pd.setTitle(code.title());
        pd.setProperty(CODE_PROPERTY, code.name());
        return pd;
    }
}
