package dev.pocketllama.security;

/**
 * UI-thread transitions, read from the WebView and workers. The only persisted
 * value is the timeout preference. A background session cannot use the bridge.
 */
final class AccessSession {
    static final int DEFAULT_SECONDS = 60;
    private volatile boolean open;
    private volatile long epoch;
    private long stoppedAt = -1;
    private long graceMs;

    static boolean supported(int seconds) {
        return seconds == 0 || seconds == 30 || seconds == 60 || seconds == 300;
    }

    boolean isOpen() { return open; }
    long epoch() { return epoch; }

    void unlock() {
        stoppedAt = -1;
        open = true;
    }

    void lock() {
        open = false;
        stoppedAt = -1;
        epoch++;
    }

    void background(long elapsedMs, int seconds) {
        boolean eligible = open && supported(seconds) && seconds > 0;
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
        open = deviceUnlocked && elapsedMs >= start && elapsedMs - start < graceMs;
    }
}
