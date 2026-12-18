package com.tradewind.ch04;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentNavigableMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * In-memory stand-in for the orders table. Listing is newest-first, which is what a trading UI wants.
 * Both pagination styles exist on purpose, so a test can show that only the cursor one survives inserts.
 */
public class OrderRepository {

    private final AtomicLong sequence = new AtomicLong();
    private final ConcurrentNavigableMap<Long, Order> bySeq = new ConcurrentSkipListMap<>();
    private final Map<UUID, Order> byId = new ConcurrentHashMap<>();

    public long nextSeq() {
        return sequence.incrementAndGet();
    }

    public Order save(Order order) {
        bySeq.put(order.seq(), order);
        byId.put(order.id(), order);
        return order;
    }

    public Optional<Order> findById(UUID id) {
        return Optional.ofNullable(byId.get(id));
    }

    public int count() {
        return byId.size();
    }

    /**
     * Keyset ("seek") pagination: WHERE seq &lt; :cursor ORDER BY seq DESC LIMIT n. The position is a
     * VALUE, not a row count, so rows inserted at the head cannot shift it. Also cheap in a real
     * database (index seek) where OFFSET n must scan and discard n rows.
     */
    public List<Order> pageBefore(String ownerId, Long beforeSeq, int limit) {
        var view = beforeSeq == null ? bySeq.descendingMap() : bySeq.headMap(beforeSeq, false).descendingMap();
        List<Order> out = new ArrayList<>();
        for (Order o : view.values()) {
            if (o.ownerId().equals(ownerId)) {
                out.add(o);
                if (out.size() == limit) break;
            }
        }
        return out;
    }

    /** The naive alternative: "skip N rows". Kept to demonstrate the duplicate/skip anomaly. */
    public List<Order> pageByOffset(String ownerId, int offset, int limit) {
        return bySeq.descendingMap().values().stream()
                .filter(o -> o.ownerId().equals(ownerId))
                .skip(offset).limit(limit).toList();
    }
}
