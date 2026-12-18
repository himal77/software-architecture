package com.tradewind.ch04;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;

/**
 * Request body of {@code POST /v1/orders}. Note what is NOT here: no {@code ownerId}, no {@code status}.
 * Because the body type simply has no such fields, mass assignment ({@code "isAdmin": true}) is
 * impossible by construction; identity comes only from the trusted gateway header.
 */
public record OrderRequest(
        @NotBlank @Pattern(regexp = "[A-Z]{2,10}/[A-Z]{2,10}", message = "must look like BTC/EUR") String symbol,
        @NotNull Order.Side side,
        @Positive long quantity,
        @NotNull @Positive BigDecimal limitPrice) {

    /**
     * Normalise the price so "10.0" and "10.00" are the SAME request. Idempotency compares requests with
     * equals(); without this a harmless client re-serialisation would be reported as a conflict.
     */
    public OrderRequest {
        limitPrice = limitPrice == null ? null : limitPrice.stripTrailingZeros();
    }
}
