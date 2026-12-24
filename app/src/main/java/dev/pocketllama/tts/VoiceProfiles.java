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
    public interface KeySource { SecretKey get() throws Exception; }
    private static final String NAME = "pokka-voice-v1.bin";
    static final int MAX_BYTES = 8 + 63 * 32 * 4;
    private final File target;
    private final KeySource keys;
    private byte[] candidate;
    private long candidateId;

    public VoiceProfiles(File vault, KeySource keys) {
        target = new File(vault, NAME);
        this.keys = keys;
    }
    public boolean available() { return target.isFile(); }

    static void verify(byte[] data) throws IOException {
        if (data.length < 8 || data.length > MAX_BYTES) throw new IOException();
        ByteBuffer in = ByteBuffer.wrap(data);
        if (in.getInt() != 0x504b5631) throw new IOException(); // PKV1
        int frames = in.getInt();
        if (frames < 38 || frames > 63 || in.remaining() != frames * 128) throw new IOException();
        in.order(ByteOrder.LITTLE_ENDIAN);
        while (in.hasRemaining()) if (!Float.isFinite(in.getFloat())) throw new IOException();
    }

    synchronized void stage(long id, byte[] data) throws IOException {
        verify(data);
        discard();
        candidateId = id;
        candidate = data.clone();
    }

    public synchronized void discard() {
        if (candidate != null) Arrays.fill(candidate,(byte)0);
        candidate = null;
        candidateId = 0;
    }

    private synchronized byte[] pending(long id) throws IOException {
        if (id <= 0 || id != candidateId || candidate == null) throw new IOException();
        return candidate.clone();
    }

    byte[] read(long audition) throws Exception {
        if (audition != 0) return pending(audition);
        byte[] data = EncryptedFiles.read(target, keys.get(), "vault/"+NAME, MAX_BYTES);
        try { verify(data); return data; }
        catch (IOException invalid) { Arrays.fill(data,(byte)0); throw invalid; }
    }

    public void accept(long id) throws Exception {
        byte[] data = pending(id);
        try {
            SecretKey key = keys.get();
            synchronized (this) {
                if (candidate == null || candidateId != id) throw new IOException();
                EncryptedFiles.write(target, key, "vault/"+NAME, data);
                discard();
            }
        } finally { Arrays.fill(data,(byte)0); }
    }

    public synchronized void delete() throws IOException {
        discard();
        Files.deleteIfExists(new File(target.getParentFile(), target.getName()+".tmp").toPath());
        Files.deleteIfExists(target.toPath());
    }
}
