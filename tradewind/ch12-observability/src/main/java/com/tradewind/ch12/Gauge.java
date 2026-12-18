package com.tradewind.ch12;

/** Point-in-time value that can go up and down (queue depth, open connections, in-flight requests). */
public final class Gauge {
    private double value;

    public synchronized void set(double v) { value = v; }
    public synchronized void add(double d) { value += d; }
    public synchronized double value() { return value; }
}
