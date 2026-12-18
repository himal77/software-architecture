package com.tradewind.ch10;

import java.math.BigDecimal;

/** Wires a store, repository and service together for tests. */
final class Fixture {
    final EventStore store = new EventStore(EventCodec.standard());
    final WalletRepository repo;
    final WalletService service;

    Fixture(int snapshotEvery) {
        repo = new WalletRepository(store, new SnapshotPolicy(snapshotEvery));
        service = new WalletService(store, repo);
    }

    static BigDecimal bd(String s) { return new BigDecimal(s); }
}
