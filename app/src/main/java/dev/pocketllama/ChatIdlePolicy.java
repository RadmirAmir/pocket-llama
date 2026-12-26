package dev.pocketllama;

import java.util.concurrent.TimeUnit;

/** Chat turns can span a model unload and reload when RAG borrows memory. */
final class ChatIdlePolicy {
    static final long TIMEOUT_MS = TimeUnit.MINUTES.toMillis(3);
    private long deadline;
    private int turns;
    private boolean enabled;

    synchronized void launch(boolean play, boolean summary) {
        enabled = play && !summary;
        deadline = 0;
    }

    synchronized void stopped() {
        // Only the chat worker owns its turn count, including between service instances.
        enabled = false;
        deadline = 0;
    }

    synchronized void begin() {
        turns++;
    }

    synchronized void end(long now) {
        if (--turns == 0 && deadline != 0) deadline = now + TIMEOUT_MS;
    }

    /** Serialize expiry with begin(). A zero delay means no callback should be scheduled. */
    synchronized long check(boolean ready, long now, Runnable expire) {
        if (!enabled || !ready) {
            deadline = 0;
            return 0;
        }
        if (deadline == 0) deadline = now + TIMEOUT_MS;
        if (turns != 0) return TIMEOUT_MS;
        if (now < deadline) return deadline - now;
        expire.run();
        return 0;
    }
}
