package com.tradewind.ch15;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.stream.Collectors;

/**
 * A single-threaded sequencer around one {@link OrderBook}.
 *
 * Why ONE thread per symbol and no locks: matching is inherently order-dependent (who arrived first wins), so
 * the only correct answer is a single total order of commands. Producers (gateways) put commands on a queue;
 * the queue's order IS the sequence; one thread applies them one after another. There is nothing to lock because
 * nothing is shared, no thread can observe a half-updated book, and no two runs can interleave differently.
 * That determinism is what real exchanges rely on: the input log is the source of truth, a standby engine
 * replays the same log to reach an identical state (failover), and regulators can re-run a day to prove who
 * traded with whom. Scale comes from sharding by symbol (many engines), not from parallelising one book.
 */
public final class MatchingEngine {

    public sealed interface Command {
        record New(Order order) implements Command {}
        record Cancel(long orderId) implements Command {}
        record Amend(long orderId, long price, long quantity) implements Command {}
        /** Poison pill that tells the engine thread to drain and exit. */
        record Stop() implements Command {}
    }

    private final OrderBook book;
    private final BlockingQueue<Command> queue;
    private final Thread worker;
    // Both lists are written only by the worker thread and read only after join(), which gives the happens-before.
    private final List<Command> inputLog = new ArrayList<>();
    private final List<Event> output = new ArrayList<>();

    public MatchingEngine(String symbol, int queueCapacity) {
        this.book = new OrderBook(symbol);
        // Bounded: when the engine is saturated producers block (back-pressure) instead of exhausting memory.
        this.queue = new ArrayBlockingQueue<>(queueCapacity);
        this.worker = new Thread(this::run, "matching-" + symbol);
    }

    public void start() { worker.start(); }

    public void enqueue(Command c) throws InterruptedException { queue.put(c); }

    /** Stops after everything already queued has been processed, and waits for the thread to finish. */
    public void shutdown() throws InterruptedException {
        queue.put(new Command.Stop());
        worker.join();
    }

    private void run() {
        try {
            while (true) {
                Command c = queue.take();
                if (c instanceof Command.Stop) return;
                inputLog.add(c);
                output.addAll(apply(book, c));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Valid only after {@link #shutdown()}. */
    public List<Command> inputLog() { return List.copyOf(inputLog); }

    /** Valid only after {@link #shutdown()}. */
    public List<Event> output() { return List.copyOf(output); }

    public OrderBook book() { return book; }

    static List<Event> apply(OrderBook book, Command c) {
        return switch (c) {
            case Command.New n -> book.submit(n.order());
            case Command.Cancel x -> book.cancel(x.orderId());
            case Command.Amend a -> book.amend(a.orderId(), a.price(), a.quantity());
            case Command.Stop s -> List.of();
        };
    }

    /** Synchronous replay of a command log into a fresh book; the result must equal the live engine's output. */
    public static List<Event> replay(String symbol, List<Command> log) {
        var book = new OrderBook(symbol);
        var out = new ArrayList<Event>();
        for (Command c : log) out.addAll(apply(book, c));
        return out;
    }

    public static OrderBook replayBook(String symbol, List<Command> log) {
        var book = new OrderBook(symbol);
        for (Command c : log) apply(book, c);
        return book;
    }

    /** Canonical text form of an output stream; equal logs must yield byte-identical text. */
    public static String render(List<Event> events) {
        return events.stream().map(Object::toString).collect(Collectors.joining("\n"));
    }
}
