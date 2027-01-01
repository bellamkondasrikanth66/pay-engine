package com.payengine.ledger.exception;

import java.net.URI;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import com.payengine.ledger.metrics.LedgerMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

import org.springframework.beans.TypeMismatchException;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Turns every exception into a problem detail with the same set of properties. */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    private final LedgerMetrics metrics;

    ApiExceptionHandler(LedgerMetrics metrics) {
        this.metrics = metrics;
    }

    @ExceptionHandler(LedgerException.class)
    ResponseEntity<Object> handleRejection(LedgerException ex, WebRequest request) {
        metrics.refused(ex.code());
        return respond(ex.code(), ex.getMessage(), request);
    }

    /** The posting was rolled back after its last retry, so the client may safely try again. */
    @ExceptionHandler(ConcurrencyFailureException.class)
    ResponseEntity<Object> handleContention(ConcurrencyFailureException ex, WebRequest request) {
        log.warn("Request failed because of database contention", ex);
        metrics.refused(ErrorCode.LEDGER_BUSY);
        return respond(ErrorCode.LEDGER_BUSY,
                "Nothing was posted because the accounts are busy. Retry with the same idempotency key.", request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handleUnexpected(Exception ex, WebRequest request) {
        log.error("Unexpected error while handling a request", ex);
        return respond(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Internal server error",
                "An unexpected error occurred.", request);
    }

    /** Covers validation of request bodies and of query parameters. */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<InvalidField> errors = ex.getFieldErrors().stream()
                .map(ApiExceptionHandler::toInvalidField)
                .sorted(Comparator.comparing(InvalidField::field).thenComparing(InvalidField::message))
                .toList();
        return respondInvalid(errors, request);
    }

    /** Covers values of the wrong type in the path and in headers. */
    @Override
    protected ResponseEntity<Object> handleTypeMismatch(TypeMismatchException ex, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        return respondInvalid(
                List.of(new InvalidField(ex.getPropertyName(), describeExpected(ex.getRequiredType()))), request);
    }

    @Override
    protected ResponseEntity<Object> handleServletRequestBindingException(ServletRequestBindingException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (ex instanceof MissingRequestHeaderException missing) {
            return respondInvalid(List.of(new InvalidField(missing.getHeaderName(), "header is required")), request);
        }
        return super.handleServletRequestBindingException(ex, headers, status, request);
    }

    /** Covers malformed JSON and values of the wrong type in the body. */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (ex.getCause() instanceof MismatchedInputException mismatch && !mismatch.getPath().isEmpty()) {
            String field = mismatch.getPath().stream()
                    .map(JacksonException.Reference::getPropertyName)
                    .collect(Collectors.joining("."));
            String message = mismatch instanceof UnrecognizedPropertyException
                    ? "is not supported"
                    : describeExpected(mismatch.getTargetType());
            return respondInvalid(List.of(new InvalidField(field, message)), request);
        }
        return respond(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", "Malformed request",
                "The request body is missing or is not valid JSON.", request);
    }

    /** Every response, including those built by the superclass, passes through here. */
    @Override
    protected ResponseEntity<Object> createResponseEntity(Object body, HttpHeaders headers, HttpStatusCode status,
            WebRequest request) {
        if (body instanceof ProblemDetail problem) {
            problem.setInstance(URI.create(((ServletWebRequest) request).getRequest().getRequestURI()));
            problem.setProperty("timestamp", Instant.now());
            if (!problem.getProperties().containsKey("code")) {
                problem.setProperty("code", HttpStatus.valueOf(status.value()).name());
            }
        }
        return super.createResponseEntity(body, headers, status, request);
    }

    private ResponseEntity<Object> respondInvalid(List<InvalidField> errors, WebRequest request) {
        ProblemDetail problem = problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed",
                "One or more fields are invalid.");
        problem.setProperty("errors", errors);
        return createResponseEntity(problem, new HttpHeaders(), HttpStatus.BAD_REQUEST, request);
    }

    private ResponseEntity<Object> respond(ErrorCode code, String detail, WebRequest request) {
        return respond(code.status(), code.name(), code.title(), detail, request);
    }

    private ResponseEntity<Object> respond(HttpStatus status, String code, String title, String detail,
            WebRequest request) {
        return createResponseEntity(problem(status, code, title, detail), new HttpHeaders(), status, request);
    }

    private static ProblemDetail problem(HttpStatus status, String code, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        problem.setProperty("code", code);
        return problem;
    }

    private static InvalidField toInvalidField(FieldError error) {
        // A failed conversion has a default message that names internal Java types.
        String message = error.isBindingFailure() ? "has an invalid value" : error.getDefaultMessage();
        return new InvalidField(error.getField(), message);
    }

    private static String describeExpected(Class<?> type) {
        if (type != null && type.isEnum()) {
            return Arrays.stream(type.getEnumConstants())
                    .map(Object::toString)
                    .collect(Collectors.joining(", ", "must be one of: ", ""));
        }
        return UUID.class.equals(type) ? "must be a valid UUID" : "has an invalid value";
    }
}
