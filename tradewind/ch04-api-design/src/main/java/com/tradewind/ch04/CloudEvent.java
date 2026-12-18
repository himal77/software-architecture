package com.tradewind.ch04;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * CloudEvents 1.0 envelope (CNCF). One envelope for every topic means one parser, one logging pattern
 * and one dedup strategy. {@code id} + {@code source} together are the dedup key: consumers see
 * at-least-once delivery, so duplicates WILL arrive.
 */
public record CloudEvent(String specversion, String id, String source, String type, String time,
                         String datacontenttype, Map<String, Object> data) {

    private static final Pattern REVERSE_DNS = Pattern.compile("[a-z0-9]+(\\.[a-z0-9]+){2,}");

    public CloudEvent {
        if (!"1.0".equals(specversion)) throw new IllegalArgumentException("specversion must be 1.0");
        requireText(id, "id");
        requireText(source, "source");
        requireText(type, "type");
        if (!REVERSE_DNS.matcher(type).matches())
            throw new IllegalArgumentException("type must be reverse-DNS, e.g. com.tradewind.order.placed");
        Instant.parse(Objects.requireNonNull(time, "time is required")); // fails fast on non ISO-8601
        data = data == null ? Map.of() : Map.copyOf(data);
    }

    /**
     * Event-carried state transfer: the event holds what most consumers need (symbol, side, quantity),
     * so notification/analytics never have to call back into the order service.
     */
    public static CloudEvent orderPlaced(Order o, Supplier<String> idSupplier) {
        return new CloudEvent("1.0", idSupplier.get(), "/tradewind/order-api", "com.tradewind.order.placed",
                o.createdAt().toString(), "application/json",
                Map.of("orderId", o.id().toString(), "accountId", o.ownerId(), "symbol", o.symbol(),
                        "side", o.side().name(), "quantity", o.quantity(),
                        "limitPrice", o.limitPrice().toPlainString()));
    }

    /** Dedup key: id is only unique per source. */
    public String dedupKey() {
        return source + "|" + id;
    }

    private static void requireText(String v, String name) {
        if (v == null || v.isBlank()) throw new IllegalArgumentException(name + " is required");
    }
}
