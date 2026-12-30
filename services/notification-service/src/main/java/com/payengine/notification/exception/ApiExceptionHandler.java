package com.payengine.notification.exception;

import java.net.URI;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Turns every exception into a problem detail with the same set of properties. */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(NotificationException.class)
    ResponseEntity<Object> handleRefused(NotificationException ex, WebRequest request) {
        return respond(ex.code(), ex.getMessage(), request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handleUnexpected(Exception ex, WebRequest request) {
        log.error("Unexpected error while handling a request", ex);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
                "An unexpected error occurred.");
        problem.setTitle("Internal server error");
        problem.setProperty("code", "INTERNAL_ERROR");
        return createResponseEntity(problem, new HttpHeaders(), HttpStatus.INTERNAL_SERVER_ERROR, request);
    }

    /** Covers validation of query parameters. */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<InvalidField> errors = ex.getFieldErrors().stream()
                .map(ApiExceptionHandler::toInvalidField)
                .sorted(Comparator.comparing(InvalidField::field).thenComparing(InvalidField::message))
                .toList();
        return respondInvalid(errors, request);
    }

    /** Covers values of the wrong type in the path. */
    @Override
    protected ResponseEntity<Object> handleTypeMismatch(TypeMismatchException ex, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        return respondInvalid(
                List.of(new InvalidField(ex.getPropertyName(), describeExpected(ex.getRequiredType()))), request);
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
        ProblemDetail problem = problem(ErrorCode.INVALID_NOTIFICATION_REQUEST, "One or more fields are invalid.");
        problem.setProperty("errors", errors);
        return createResponseEntity(problem, new HttpHeaders(), HttpStatus.BAD_REQUEST, request);
    }

    private ResponseEntity<Object> respond(ErrorCode code, String detail, WebRequest request) {
        return createResponseEntity(problem(code, detail), new HttpHeaders(), code.status(), request);
    }

    private static ProblemDetail problem(ErrorCode code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(code.status(), detail);
        problem.setTitle(code.title());
        problem.setProperty("code", code.name());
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
