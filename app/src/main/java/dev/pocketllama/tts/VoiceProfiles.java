package dev.pocketllama.tts;

import dev.pocketllama.photo.EncryptedFiles;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.Arrays;

import javax.crypto.SecretKey;

/** One encrypted voice template. An audition is volatile until explicitly accepted. */
public final class VoiceProfiles {
    public interface KeySource {
        SecretKey get() throws Exception;
    }

    // Keep the filename and authenticated data stable for existing encrypted profiles.
    private static final String NAME = "pokka-voice-v1.bin";
    private static final int POKKA = 0x504b5631, ZONOS = 0x5a335631; // PKV1, Z3V1
    static final int MAX_BYTES = 8 + 63 * 32 * 4;
    // A previous activity can still be finishing a write. Keep disk work off
    // the instance monitor used by discard() on pause and vault lock.
    private static final Object WRITES = new Object();
    private final File target;
    private final KeySource keys;
    private byte[] candidate;
    private long candidateId;
    private long generation;
    private boolean heard;

    public VoiceProfiles(File vault, KeySource keys) {
        target = new File(vault, NAME);
        this.keys = keys;
    }

    public boolean available() {
        return target.isFile();
    }

    static boolean isZonos(byte[] profile) {
        return profile.length >= 8 && ByteBuffer.wrap(profile).getInt() == ZONOS;
    }

    static void verify(byte[] data) throws IOException {
        if (data.length < 8 || data.length > MAX_BYTES) throw new IOException();
        ByteBuffer in = ByteBuffer.wrap(data);
        int format = in.getInt(), count = in.getInt();
        if (format == ZONOS) {
            if (count != 192 || in.remaining() != count * 4) throw new IOException();
        } else if (format != POKKA || count < 38 || count > 63 || in.remaining() != count * 128) {
            throw new IOException();
        }
        in.order(ByteOrder.LITTLE_ENDIAN);
        boolean nonzero = false;
        while (in.hasRemaining()) {
            float x = in.getFloat();
            if (!Float.isFinite(x)) throw new IOException();
            nonzero |= x != 0f;
        }
        if (format == ZONOS && !nonzero) throw new IOException();
    }

    synchronized void stage(long id, byte[] data) throws IOException {
        if (id <= 0) throw new IOException();
        verify(data);
        discard();
        candidateId = id;
        candidate = data.clone();
    }

    public synchronized void discard() {
        generation++;
        heard = false;
        if (candidate != null) Arrays.fill(candidate, (byte) 0);
        candidate = null;
        candidateId = 0;
    }

    public synchronized boolean needsPreview(long id) {
        return candidate != null && candidateId == id && isZonos(candidate) && !heard;
    }

    synchronized long beginPreview(long id) throws IOException {
        if (id <= 0 || candidate == null || candidateId != id) throw new IOException();
        heard = false;
        return ++generation;
    }

    synchronized void completedPreview(long attempt) {
        if (candidate != null && attempt == generation) heard = true;
    }

    private synchronized byte[] pending(long id) throws IOException {
        if (id <= 0 || id != candidateId || candidate == null) throw new IOException();
        return candidate.clone();
    }

    byte[] read(long audition) throws Exception {
        if (audition != 0) return pending(audition);
        byte[] data = EncryptedFiles.read(target, keys.get(), "vault/" + NAME, MAX_BYTES);
        try {
            verify(data);
            return data;
        } catch (IOException invalid) {
            Arrays.fill(data, (byte) 0);
            throw invalid;
        }
    }

    public void accept(long id) throws Exception {
        byte[] selected;
        byte[] copy;
        synchronized (this) {
            if (needsPreview(id)) throw new IOException();
            copy = pending(id);
            selected = candidate;
        }
        try {
            SecretKey key = keys.get();
            synchronized (WRITES) {
                try (EncryptedFiles.PendingWrite pending =
                        EncryptedFiles.prepare(target, key, "vault/" + NAME, copy)) {
                    synchronized (this) {
                        // Every stage creates a new array, even if the same ticket is reused.
                        if (candidate != selected || needsPreview(id)) throw new IOException();
                        pending.commit();
                        discard();
                    }
                }
            }
        } finally {
            Arrays.fill(copy, (byte) 0);
        }
    }

    public void delete() throws IOException {
        discard();
        synchronized (WRITES) {
            Files.deleteIfExists(
                    new File(target.getParentFile(), target.getName() + ".tmp").toPath());
            Files.deleteIfExists(target.toPath());
        }
    }
}
