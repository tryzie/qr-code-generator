package com.eventdrop.http;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Fixed-window in-memory limiter. Good enough for a single node; swap for Redis when running several. */
public final class RateLimiter {
    private record Window(long minute, AtomicInteger count) {}
    private static final ConcurrentHashMap<String, Window> WINDOWS = new ConcurrentHashMap<>();

    private RateLimiter() {}

    /** Throws 429 when the key has made more than {@code perMinute} calls in the current minute. */
    public static void check(String key, int perMinute) {
        long minute = System.currentTimeMillis() / 60_000;
        Window w = WINDOWS.compute(key, (k, old) -> old == null || old.minute != minute
                ? new Window(minute, new AtomicInteger()) : old);
        if (w.count.incrementAndGet() > perMinute) {
            throw new ApiException(429, "RATE_LIMITED", "Too many requests. Please wait a moment and try again.");
        }
    }

    public static void cleanup() {
        long minute = System.currentTimeMillis() / 60_000;
        WINDOWS.entrySet().removeIf(e -> e.getValue().minute < minute);
    }
}
