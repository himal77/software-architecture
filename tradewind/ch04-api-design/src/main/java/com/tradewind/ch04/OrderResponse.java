package com.tradewind.ch04;

/**
 * Public contract of an order. Money is a STRING (never a JSON number: JavaScript clients would parse it
 * as a double). Adding a field here is a non-breaking change; removing or renaming one is breaking, and
 * {@link ContractChecker} is what notices.
 */
public record OrderResponse(String id, String symbol, String side, long quantity, String limitPrice,
                            String status, String createdAt) {
}
