package dev.pocketllama.security;

public final class AccessSessionTests {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        check(AccessSession.DEFAULT_SECONDS == 60, "one-minute default");
        for (int seconds : new int[]{0, 30, 60, 300, -1, 1, 301, Integer.MAX_VALUE}) {
            AccessSession s = new AccessSession();
            s.foreground(900, true);
            check(!s.isOpen(), "no unlock after process death");
            s.background(901, seconds);
            s.foreground(902, true);
            check(!s.isOpen(), "leaving a PIN prompt cannot grant access");
            s.unlock();
            long epoch = s.epoch();
            check(s.accepts(epoch), "fresh session");
            s.background(1000, seconds);
            long hidden = s.epoch();
            check(!s.accepts(hidden) && !s.accepts(epoch), "closed to bridge");
            check(!s.isOpen() && s.epoch() != epoch, "revoke hidden WebView and queued work");
            boolean timed = seconds == 30 || seconds == 60 || seconds == 300;
            s.foreground(1000 + (timed ? seconds * 1000L - 1 : 0), true);
            check(s.isOpen() == timed, "strict or quick return " + seconds);
            check(!s.accepts(epoch) && !s.accepts(hidden), "no work from before or during a lock");
            if (!timed) continue;
            check(s.accepts(s.epoch()), "new work accepted during grace");

            s.background(500000, seconds);
            s.foreground(500000 + seconds * 1000L, true);
            check(!s.isOpen(), "exact expiry even without running a callback");
            s.unlock();
            s.background(700000, seconds);
            s.lock();
            s.foreground(700001, true);
            check(!s.isOpen(), "manual lock or screen off cancels grace");
            s.unlock();
            s.background(800000, seconds);
            s.foreground(800001, false);
            s.foreground(800002, true);
            check(!s.isOpen(), "device locked on first return");
            s.unlock();
            s.background(900000, seconds);
            s.foreground(899999, true);
            check(!s.isOpen(), "clock moved backwards");
        }
        System.out.println("PASS: PIN grace, deadlines, process death, immediate lock, screen off and stale requests");
    }
}
