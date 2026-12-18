package com.tradewind.ch02;

/**
 * Logical clock: orders events by causality without trusting wall clocks (skew, drift, NTP stepping backwards).
 * Guarantee: if A happened-before B then L(A) < L(B). The converse does NOT hold, so Lamport timestamps
 * cannot tell you two events were concurrent; that is what VectorClock is for.
 */
public class LamportClock {
    private long time;

    /** A local event, including the moment just before sending. */
    public synchronized long tick() {
        return ++time;
    }

    /** On receive jump past everything the sender had seen, so the receive is ordered after the send. */
    public synchronized long receive(long remoteTime) {
        time = Math.max(time, remoteTime) + 1;
        return time;
    }

    public synchronized long time() {
        return time;
    }
}
