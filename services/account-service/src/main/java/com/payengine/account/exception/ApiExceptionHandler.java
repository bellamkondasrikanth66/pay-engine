package com.payengine.account.exception;

import java.net.URI;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import com.payengine.account.account.AccountNotFoundException;
import com.payengine.account.customer.CustomerNotFoundException;
import com.payengine.account.customer.DuplicateEmailException;
import com.payengine.account.demo.DemoWorkspaceException;
import com.payengine.account.simulation.SimulationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.exc.MismatchedInputException;

import org.springframework.beans.TypeMismatchException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Turns every exception into a problem detail with the same set of properties. */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(CustomerNotFoundException.class)
    ResponseEntity<Object> handleCustomerNotFound(CustomerNotFoundException ex, WebRequest request) {
        return respond(HttpStatus.NOT_FOUND, "CUSTOMER_NOT_FOUND", "Customer not found", ex.getMessage(), request);
    }

    @ExceptionHandler(AccountNotFoundException.class)
    ResponseEntity<Object> handleAccountNotFound(AccountNotFoundException ex, WebRequest request) {
        return respond(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "Account not found", ex.getMessage(), request);
    }

    @ExceptionHandler(DuplicateEmailException.class)
    ResponseEntity<Object> handleDuplicateEmail(DuplicateEmailException ex, WebRequest request) {
        return respond(HttpStatus.CONFLICT, "DUPLICATE_EMAIL", "Duplicate email", ex.getMessage(), request);
    }

    @ExceptionHandler(DemoWorkspaceException.class)
    ResponseEntity<Object> handleDemoWorkspace(DemoWorkspaceException ex, WebRequest request) {
        return respond(ex.status(), ex.code(), "Demo workspace not available", ex.getMessage(), request);
    }

    @ExceptionHandler(SimulationException.class)
    ResponseEntity<Object> handleSimulation(SimulationException ex, WebRequest request) {
        return respond(ex.status(), ex.code(), "Simulation not available", ex.getMessage(), request);
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ResponseEntity<Object> handleConcurrentModification(WebRequest request) {
        return respond(HttpStatus.CONFLICT, "CONCURRENT_MODIFICATION", "Concurrent modification",
                "The resource was changed by another request. Fetch it again and retry.", request);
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

    /** Covers single parameters and headers. */
    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<InvalidField> errors = ex.getParameterValidationResults().stream()
                .flatMap(result -> result.getResolvableErrors().stream().map(error -> new InvalidField(
                        result.getMethodParameter().getParameterName(), error.getDefaultMessage())))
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

    /** Covers malformed JSON and values of the wrong type in the body. */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (ex.getCause() instanceof MismatchedInputException mismatch && !mismatch.getPath().isEmpty()) {
            String field = mismatch.getPath().stream()
                    .map(JacksonException.Reference::getPropertyName)
                    .collect(Collectors.joining("."));
            return respondInvalid(
                    List.of(new InvalidField(field, describeExpected(mismatch.getTargetType()))), request);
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
