package dev.pocketllama.tts;

import java.io.File;

/** Keep the decision for the entire request. Only production gaps count, never AudioTrack waits. */
final class ZonosPolicy {
    static final long DISK_RESERVE = 64L * 1024 * 1024;
    static final int RATE = 44100;
    static final int START_FRAMES = RATE * 3 / 4;
    private static volatile long retryAt;
    private long samples, waitMs, lastPacket = -1;

    static long additionalBytes(File target, long expected) {
        return target.isFile() && target.length() == expected ? 0 : expected;
    }

    static boolean fits(long usable, long missing) {
        return missing >= 0 && usable >= DISK_RESERVE && usable - DISK_RESERVE >= missing;
    }

    static boolean retryAllowed(long now) {
        return now >= retryAt;
    }

    // Session-only cooldown. An explicit Pokka choice never uses or updates this estimate.
    void arrived(long now, int frames) {
        if (lastPacket < 0) return;
        samples += frames;
        waitMs += Math.max(0, now - lastPacket);
        if (samples >= 3L * RATE && waitMs * RATE > samples * 1150) retryAt = now + 15 * 60_000L;
    }

    void sent(long now) {
        lastPacket = now;
    }
}
