package com.tradewind.ch04;

import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.util.UUID;

/**
 * {@code /v1} is in the URL: explicit, routable, cacheable (the industry default for public APIs).
 *
 * <p>Identity arrives in {@code X-User-Id}, set by the API gateway AFTER it validated the JWT. The
 * service trusts only that header, never a user id from the path or body (path params are untrusted input).
 */
@RestController
@RequestMapping("/v1/orders")
public class OrderController {

    static final String USER_HEADER = "X-User-Id";

    private final OrderService service;

    public OrderController(OrderService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<OrderResponse> place(
            @RequestHeader(value = USER_HEADER, required = false) String userId,
            // Required: a POST without a key cannot be retried safely, so we refuse to accept it.
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody OrderRequest request) {
        requireUser(userId);
        OrderService.Placed placed = service.place(userId, idempotencyKey, request);
        ResponseEntity.BodyBuilder response = ResponseEntity
                .created(URI.create("/v1/orders/" + placed.order().id()));
        // A replay returns the ORIGINAL status and body; this extra header only tells a curious client.
        if (placed.replayed()) response.header("Idempotent-Replayed", "true");
        return response.body(placed.order().toResponse());
    }

    @GetMapping("/{id}")
    public OrderResponse get(@RequestHeader(value = USER_HEADER, required = false) String userId,
                             @PathVariable("id") UUID id) {
        requireUser(userId);
        return service.get(userId, id).toResponse();
    }

    @GetMapping
    public Page<OrderResponse> list(@RequestHeader(value = USER_HEADER, required = false) String userId,
                                    @RequestParam(name = "cursor", required = false) String cursor,
                                    @RequestParam(name = "limit", required = false) Integer limit) {
        requireUser(userId);
        return service.list(userId, cursor, limit);
    }

    private static void requireUser(String userId) {
        if (userId == null || userId.isBlank()) throw new UnauthenticatedException();
    }

    public static class UnauthenticatedException extends RuntimeException {
        public UnauthenticatedException() {
            super("Authentication required");
        }
    }
}
