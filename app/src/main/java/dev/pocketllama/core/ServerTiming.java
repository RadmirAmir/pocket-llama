package dev.pocketllama.core;

import java.util.concurrent.TimeUnit;

/**
 * All input times use Android elapsedRealtime. Quicker startup polls must not multiply
 * memory/thermal samples or reduce the consecutive pressure window.
 */
public final class ServerTiming {
    public static final long WAKE_TIMEOUT = TimeUnit.MINUTES.toMillis(15);
    private static final long RENEW_EVERY = TimeUnit.MINUTES.toMillis(12);
    private static final long START_TIMEOUT = TimeUnit.MINUTES.toMillis(10);
    private static final long MONITOR_MS = 2000;
    private final long start;
    private long lastSample;

    public ServerTiming(long now) {
        start = now;
        lastSample = now - MONITOR_MS;
    }

    public boolean sample(long now) {
        if (now - lastSample < MONITOR_MS) return false;
        lastSample = now;
        return true;
    }

    public boolean timedOut(long now) {
        return now - start >= START_TIMEOUT;
    }

    public static boolean renew(long now, long acquired) {
        return acquired < 0 || now - acquired >= RENEW_EVERY;
    }

    public long waitMillis(long now, boolean ready) {
        long next = Math.max(1, MONITOR_MS - (now - lastSample));
        if (ready) return next;
        long age = now - start;
        if (age < 5000) return Math.min(next, 250);
        if (age < 20000) return Math.min(next, 500);
        return next;
    }
}
