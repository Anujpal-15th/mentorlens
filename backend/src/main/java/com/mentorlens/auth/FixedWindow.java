package com.mentorlens.auth;

import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * At most max calls per key in each window, one minute unless given.
 * ponytail: in memory, single instance only. Use a shared store when running several instances.
 */
public final class FixedWindow<K> {
    static final long WINDOW_MILLIS = 60_000;

    private final int max;
    private final long window;
    private final LongSupplier millis;
    private final Map<K, Integer> counts = new HashMap<>(); // cleared each window, so it cannot grow without end
    private long windowStart;

    FixedWindow(int max, LongSupplier millis) {
        this(max, WINDOW_MILLIS, millis);
    }

    public FixedWindow(int max, long window, LongSupplier millis) {
        this.max = max;
        this.window = window;
        this.millis = millis;
        windowStart = millis.getAsLong();
    }

    public synchronized boolean allow(K key) {
        long now = millis.getAsLong();
        // a clock set back also starts a new window, or the old one would stay shut until the clock caught up
        if (now < windowStart || now - windowStart >= window) {
            counts.clear();
            windowStart = now;
        }
        return counts.merge(key, 1, Integer::sum) <= max;
    }
}
