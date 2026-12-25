package dev.pocketllama.security;

import android.app.Activity;
import android.content.Intent;

import java.util.*;

/** Process-local UI authorization. Background services keep their existing work. */
public final class GateSession {
    private static final AccessSession session = new AccessSession();
    private static boolean showing;
    private static final Set<SecureActivity> screens =
            Collections.newSetFromMap(new WeakHashMap<>());

    public static long epoch() {
        return session.epoch();
    }

    public static boolean isOpen() {
        return session.isOpen();
    }

    /**
     * Work queued before leaving the app remains invalid after returning within the grace period.
     */
    public static boolean accepts(long epoch) {
        return session.accepts(epoch);
    }

    public static void requireOpen(long epoch) {
        if (!accepts(epoch)) throw new SecurityException("Введите код входа");
    }

    public static void requireOpen() {
        if (!isOpen()) throw new SecurityException("Введите код входа");
    }

    static void register(SecureActivity a) {
        screens.add(a);
    }

    static void unregister(SecureActivity a) {
        screens.remove(a);
    }

    public static void unlock() {
        session.unlock();
        showing = false;
    }

    public static void lock() {
        session.lock();
        hideScreens();
    }

    static void background(long now, int seconds) {
        // A partially verified PIN change must require the current PIN again.
        session.background(now, showing ? 0 : seconds);
        hideScreens();
    }

    static void foreground(long now, boolean deviceUnlocked) {
        session.foreground(now, deviceUnlocked);
    }

    private static void hideScreens() {
        for (SecureActivity a : new ArrayList<>(screens)) a.runOnUiThread(a::hideForLock);
    }

    static void show(Activity a) {
        if (showing || a.isFinishing()) return;
        showing = true;
        a.startActivity(new Intent(a, LockActivity.class).putExtra("return", true));
    }

    static void gateOpened() {
        showing = true;
    }

    static void gateClosed() {
        showing = false;
    }

    private GateSession() {}
}
