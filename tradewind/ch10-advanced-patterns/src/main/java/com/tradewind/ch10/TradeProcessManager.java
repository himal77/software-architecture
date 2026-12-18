package com.tradewind.ch10;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A process manager owns the state of a multi-step flow (deposit -> trade -> settle) and decides the next
 * step, including compensation. Unlike choreography, the flow is visible in one place. Each {@link #advance}
 * performs exactly one step and persists the new state, so a crashed process can resume where it stopped.
 */
public final class TradeProcessManager {
    public enum Step { STARTED, DEPOSITED, TRADE_EXECUTED, SETTLED, COMPENSATED }

    /** The external exchange: true = trade executed, false = rejected. */
    public interface TradeGateway {
        boolean execute(String tradeId);
    }

    private record Process(String walletId, BigDecimal deposit, BigDecimal cost, Step step) {}

    private final WalletService wallets;
    private final TradeGateway gateway;
    private final Map<String, Process> processes = new HashMap<>();
    private final Map<String, List<Step>> history = new HashMap<>();

    public TradeProcessManager(WalletService wallets, TradeGateway gateway) {
        this.wallets = wallets;
        this.gateway = gateway;
    }

    public void start(String processId, String walletId, BigDecimal deposit, BigDecimal cost) {
        processes.put(processId, new Process(walletId, deposit, cost, Step.STARTED));
        history.computeIfAbsent(processId, k -> new ArrayList<>()).add(Step.STARTED);
    }

    /** @return false when the process is already finished (calling again is a harmless no-op) */
    public boolean advance(String processId) {
        var p = processes.get(processId);
        switch (p.step()) {
            case STARTED -> {
                wallets.deposit(p.walletId(), p.deposit(), "PROCESS:" + processId);
                move(processId, p, Step.DEPOSITED);
            }
            case DEPOSITED -> {
                if (gateway.execute(processId)) {
                    move(processId, p, Step.TRADE_EXECUTED);
                } else {
                    // compensation: semantically undo the deposit; history itself is never deleted
                    wallets.withdraw(p.walletId(), p.deposit());
                    move(processId, p, Step.COMPENSATED);
                }
            }
            case TRADE_EXECUTED -> {
                // the tradeId makes settlement idempotent if this step is retried after a crash
                wallets.settleTrade(p.walletId(), processId, p.cost().negate());
                move(processId, p, Step.SETTLED);
            }
            case SETTLED, COMPENSATED -> { return false; }
        }
        return true;
    }

    public Step stepOf(String processId) { return processes.get(processId).step(); }

    public List<Step> historyOf(String processId) { return List.copyOf(history.get(processId)); }

    private void move(String id, Process p, Step next) {
        processes.put(id, new Process(p.walletId(), p.deposit(), p.cost(), next));
        history.get(id).add(next);
    }
}
