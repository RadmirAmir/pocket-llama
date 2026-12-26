package dev.pocketllama.voice;

public final class VoiceState {
    private VoiceState() {}

    // The recorder shares the UI process. Worker jobs in other processes still use WAL snapshots.
    private static final java.util.concurrent.CopyOnWriteArraySet<Runnable> observers =
            new java.util.concurrent.CopyOnWriteArraySet<>();

    static void observe(Runnable listener) {
        observers.add(listener);
    }

    static void stopObserving(Runnable listener) {
        observers.remove(listener);
    }

    static void changed() {
        for (Runnable listener : observers) listener.run();
    }

    public static volatile boolean recording, busy, paused;
    public static volatile float level;
    public static volatile long samples;
    public static volatile String id = "", liveText = "";
}
