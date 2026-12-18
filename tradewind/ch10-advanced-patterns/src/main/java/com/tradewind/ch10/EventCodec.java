package com.tradewind.ch10;

import java.math.BigDecimal;
import java.util.Map;

/** Translates between domain events and the persisted {@link RawEvent}; always writes the CURRENT schema. */
public final class EventCodec {
    public static final int DEPOSITED_VERSION = 2;

    private final EventUpcaster upcaster;

    public EventCodec(EventUpcaster upcaster) {
        this.upcaster = upcaster;
    }

    public static EventCodec standard() {
        return new EventCodec(EventUpcaster.standard());
    }

    public RawEvent encode(WalletEvent e) {
        return switch (e) {
            case WalletEvent.Opened o -> new RawEvent("Opened", 1, Map.of("walletId", o.walletId(), "currency", o.currency()));
            case WalletEvent.Deposited d -> new RawEvent("Deposited", DEPOSITED_VERSION,
                    Map.of("walletId", d.walletId(), "amount", d.amount().toPlainString(), "source", d.source()));
            case WalletEvent.Withdrawn w -> new RawEvent("Withdrawn", 1,
                    Map.of("walletId", w.walletId(), "amount", w.amount().toPlainString()));
            case WalletEvent.TradeSettled t -> new RawEvent("TradeSettled", 1,
                    Map.of("walletId", t.walletId(), "tradeId", t.tradeId(), "delta", t.delta().toPlainString()));
        };
    }

    public WalletEvent decode(RawEvent stored) {
        var raw = upcaster.upcast(stored);
        var d = raw.data();
        return switch (raw.type()) {
            case "Opened" -> new WalletEvent.Opened(d.get("walletId"), d.get("currency"));
            case "Deposited" -> new WalletEvent.Deposited(d.get("walletId"), new BigDecimal(d.get("amount")), d.get("source"));
            case "Withdrawn" -> new WalletEvent.Withdrawn(d.get("walletId"), new BigDecimal(d.get("amount")));
            case "TradeSettled" -> new WalletEvent.TradeSettled(d.get("walletId"), d.get("tradeId"), new BigDecimal(d.get("delta")));
            default -> throw new IllegalArgumentException("unknown event type " + raw.type());
        };
    }
}
