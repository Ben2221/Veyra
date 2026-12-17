package com.veyra.platform.web;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Turns every failure into the problem document described in docs/api-design.md. */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    public record FieldError(String field, String message) {
    }

    @ExceptionHandler
    ResponseEntity<Object> handle(ApiException exception, WebRequest request) {
        return respond(exception, exception.status(), exception.code(), exception.getMessage(), request);
    }

    @ExceptionHandler
    ResponseEntity<Object> handle(AuthenticationException exception, WebRequest request) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        ProblemDetail problem = problem(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED",
                "A valid access token is required.", List.of());
        return super.handleExceptionInternal(exception, problem, headers, HttpStatus.UNAUTHORIZED, request);
    }

    @ExceptionHandler
    ResponseEntity<Object> handle(AccessDeniedException exception, WebRequest request) {
        return respond(exception, HttpStatus.FORBIDDEN, "FORBIDDEN",
                "Your role does not allow this action.", request);
    }

    @ExceptionHandler
    ResponseEntity<Object> handle(OptimisticLockingFailureException exception, WebRequest request) {
        return respond(exception, HttpStatus.CONFLICT, "VERSION_CONFLICT",
                "The resource was changed by someone else. Reload it and try again.", request);
    }

    @ExceptionHandler
    ResponseEntity<Object> handle(DataIntegrityViolationException exception, WebRequest request) {
        log.warn("Database constraint rejected a request", exception);
        return respond(exception, HttpStatus.CONFLICT, "DATA_CONFLICT",
                "The request conflicts with existing data.", request);
    }

    @ExceptionHandler({DataAccessResourceFailureException.class, QueryTimeoutException.class,
            CannotCreateTransactionException.class})
    ResponseEntity<Object> handleUnavailableStore(Exception exception, WebRequest request) {
        log.error("Database or Redis is unavailable", exception);
        return respond(exception, HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE",
                "A required service is unavailable. Try again shortly.", request);
    }

    @ExceptionHandler
    ResponseEntity<Object> handle(Exception exception, WebRequest request) {
        log.error("Unhandled failure", exception);
        return respond(exception, HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                "The request could not be completed.", request);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException exception,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldError> errors = exception.getBindingResult().getFieldErrors().stream()
                .map(error -> new FieldError(error.getField(), error.getDefaultMessage()))
                .toList();
        return super.handleExceptionInternal(exception, validationProblem(errors), headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException exception,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldError> errors = exception.getParameterValidationResults().stream()
                .flatMap(result -> result.getResolvableErrors().stream()
                        .map(error -> new FieldError(result.getMethodParameter().getParameterName(),
                                error.getDefaultMessage())))
                .toList();
        return super.handleExceptionInternal(exception, validationProblem(errors), headers, status, request);
    }

    /** Covers the remaining exceptions that Spring MVC raises itself, such as unreadable JSON. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception exception, Object body, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        String detail = exception instanceof ErrorResponse response ? response.getBody().getDetail() : null;
        HttpStatus known = HttpStatus.resolve(status.value());
        String code = known == null ? "ERROR" : known.name();
        return super.handleExceptionInternal(exception, problem(status, code, detail, List.of()), headers, status,
                request);
    }

    private ResponseEntity<Object> respond(Exception exception, HttpStatus status, String code, String detail,
            WebRequest request) {
        return super.handleExceptionInternal(exception, problem(status, code, detail, List.of()), new HttpHeaders(),
                status, request);
    }

    private static ProblemDetail validationProblem(List<FieldError> errors) {
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "The request contains invalid values.", errors);
    }

    private static ProblemDetail problem(HttpStatusCode status, String code, String detail, List<FieldError> errors) {
        ProblemDetail problem = ProblemDetail.forStatus(status);
        problem.setDetail(detail);
        problem.setProperty("code", code);
        problem.setProperty("correlationId", MDC.get(CorrelationIdFilter.MDC_KEY));
        problem.setProperty("errors", errors);
        return problem;
    }
}
