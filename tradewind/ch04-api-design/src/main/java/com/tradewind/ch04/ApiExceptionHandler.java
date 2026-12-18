package com.tradewind.ch04;

import org.springframework.http.*;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Every error leaves the API as RFC 7807 {@code application/problem+json}: one machine-readable shape
 * ({@code type}, {@code title}, {@code status}, {@code detail}) for clients to parse, instead of
 * "200 OK with an error inside" or a different ad-hoc JSON per endpoint.
 * The base class already maps Spring's own failures (missing header, bad JSON) to ProblemDetail.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final String BASE = "https://api.tradewind.example/problems/";

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail p = problem(HttpStatus.BAD_REQUEST, "validation-failed", "Validation failed",
                "The request body is invalid");
        Map<String, String> errors = new LinkedHashMap<>();
        for (FieldError fe : ex.getBindingResult().getFieldErrors()) errors.put(fe.getField(), fe.getDefaultMessage());
        p.setProperty("errors", errors); // field-level detail, so the client can highlight the right input
        return ResponseEntity.badRequest().body(p);
    }

    @ExceptionHandler(OrderController.UnauthenticatedException.class)
    ProblemDetail unauthenticated(OrderController.UnauthenticatedException e) {
        return problem(HttpStatus.UNAUTHORIZED, "unauthenticated", "Unauthenticated", e.getMessage());
    }

    /** 404, not 403: a 403 would confirm that the order exists and belongs to somebody else. */
    @ExceptionHandler(OrderService.OrderNotFoundException.class)
    ProblemDetail notFound(OrderService.OrderNotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, "order-not-found", "Order not found", e.getMessage());
    }

    @ExceptionHandler(OrderService.IdempotencyConflictException.class)
    ProblemDetail idempotencyConflict(OrderService.IdempotencyConflictException e) {
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, "idempotency-key-reuse", "Idempotency key reused", e.getMessage());
    }

    @ExceptionHandler(PageCursor.InvalidCursorException.class)
    ProblemDetail invalidCursor(PageCursor.InvalidCursorException e) {
        return problem(HttpStatus.BAD_REQUEST, "invalid-cursor", "Invalid cursor", e.getMessage());
    }

    /** Last resort: never leak exception messages or stack traces to the outside world. */
    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception e) {
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "internal-error", "Internal error", "Unexpected error");
    }

    private static ProblemDetail problem(HttpStatus status, String slug, String title, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(status, detail);
        p.setType(URI.create(BASE + slug));
        p.setTitle(title);
        return p;
    }
}
