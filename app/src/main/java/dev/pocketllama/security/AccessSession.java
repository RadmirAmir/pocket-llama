package dev.pocketllama.security;

/**
 * UI-thread transitions, read from the WebView and workers. The only persisted value is the timeout
 * preference. A background session cannot use the bridge.
 */
final class AccessSession {
    static final int DEFAULT_SECONDS = 60;

    // Publish the flag and generation together. One UI writer, many readers.
    private static final class Grant {
        final boolean open;
        final long epoch;

        Grant(boolean open, long epoch) {
            this.open = open;
            this.epoch = epoch;
        }
    }

    private volatile Grant current = new Grant(false, 0);
    private long stoppedAt = -1;
    private long graceMs;

    static boolean supported(int seconds) {
        return seconds == 0 || seconds == 30 || seconds == 60 || seconds == 300;
    }

    boolean isOpen() {
        return current.open;
    }

    long epoch() {
        return current.epoch;
    }

    boolean accepts(long epoch) {
        Grant snapshot = current;
        return snapshot.open && snapshot.epoch == epoch;
    }

    void unlock() {
        stoppedAt = -1;
        if (!current.open) current = new Grant(true, current.epoch + 1);
    }

    void lock() {
        current = new Grant(false, current.epoch + 1);
        stoppedAt = -1;
    }

    void background(long elapsedMs, int seconds) {
        boolean eligible = current.open && supported(seconds) && seconds > 0;
        lock(); // Also invalidates requests and PIN checks started before leaving.
        if (eligible) {
            stoppedAt = elapsedMs;
            graceMs = seconds * 1000L;
        }
    }

    void foreground(long elapsedMs, boolean deviceUnlocked) {
        if (stoppedAt < 0) return;
        long start = stoppedAt;
        stoppedAt = -1;
        // Consume once, even if the clock is inconsistent or the device is locked.
        if (deviceUnlocked && elapsedMs >= start && elapsedMs - start < graceMs) unlock();
    }
}
