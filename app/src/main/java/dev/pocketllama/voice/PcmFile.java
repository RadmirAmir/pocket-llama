package dev.pocketllama.voice;

import dev.pocketllama.security.ChunkedFile;

import java.io.*;
import java.nio.*;
import java.util.Arrays;

import javax.crypto.SecretKey;

/** Encrypted 16kHz mono PCM, with no plaintext fallback. */
public final class PcmFile implements AutoCloseable {
    public static final int RATE = 16000, HEADER = 44;
    private static final int BUFFER_SAMPLES = 8192;
    private final ChunkedFile file;
    private byte[] scratch;
    private boolean closed;

    public PcmFile(File path, boolean create, SecretKey key) throws IOException {
        file = new ChunkedFile(path, create, key);
        if ((file.length() & 1) != 0) {
            file.close();
            throw new IOException("Неверная длина аудио");
        }
    }

    private void requireOpen() throws IOException {
        if (closed) throw new IOException("Файл закрыт");
    }

    private byte[] buffer() {
        if (scratch == null) scratch = new byte[2 * BUFFER_SAMPLES];
        return scratch;
    }

    public synchronized void append(short[] data, int count) throws IOException {
        requireOpen();
        if (count < 0 || count > data.length || samples() + count > 2000000000L)
            throw new IOException("Достигнут предел аудио");
        byte[] bytes = buffer();
        try {
            for (int start = 0; start < count; ) {
                int n = Math.min(BUFFER_SAMPLES, count - start);
                for (int i = 0; i < n; i++) {
                    short value = data[start + i];
                    bytes[i * 2] = (byte) value;
                    bytes[i * 2 + 1] = (byte) (value >> 8);
                }
                file.append(bytes, 0, n * 2);
                start += n;
            }
        } finally {
            Arrays.fill(bytes, 0, Math.min(BUFFER_SAMPLES, count) * 2, (byte) 0);
        }
    }

    public void checkpoint() throws IOException {
        file.checkpoint();
    }

    public long samples() {
        return file.length() / 2;
    }

    private int available(long start, int length) throws IOException {
        requireOpen();
        if (start < 0 || length < 0 || length > RATE * 31)
            throw new IOException("Неверное окно аудио");
        return (int) Math.min(length, Math.max(0, samples() - start));
    }

    public synchronized float[] read(long start, int length) throws IOException {
        float[] values = new float[available(start, length)];
        decode(start, values, values.length);
        return values;
    }

    /**
     * Fill a reusable window and clear any unused tail at EOF. Returns the number of real samples.
     */
    public synchronized int readInto(long start, float[] values) throws IOException {
        return readInto(start, values, values.length);
    }

    /** Only [0, length) belongs to this request. The caller owns the rest of the buffer. */
    public synchronized int readInto(long start, float[] values, int length) throws IOException {
        if (length < 0 || length > values.length) throw new IOException("Неверное окно аудио");
        try {
            int n = available(start, length);
            decode(start, values, n);
            Arrays.fill(values, n, length, 0f);
            return n;
        } catch (IOException failure) {
            Arrays.fill(values, 0, length, 0f);
            throw failure;
        }
    }

    private void decode(long start, float[] values, int count) throws IOException {
        if (count == 0) return;
        byte[] bytes = buffer();
        try {
            for (int offset = 0; offset < count; ) {
                int n = Math.min(BUFFER_SAMPLES, count - offset);
                if (file.read((start + offset) * 2, bytes, 0, n * 2) != n * 2)
                    throw new EOFException();
                for (int i = 0; i < n; i++) {
                    values[offset + i] =
                            (short) ((bytes[i * 2] & 255) | (bytes[i * 2 + 1] << 8)) / 32768f;
                }
                offset += n;
            }
        } finally {
            Arrays.fill(bytes, 0, Math.min(BUFFER_SAMPLES, count) * 2, (byte) 0);
        }
    }

    public int readBytes(long offset, byte[] bytes, int at, int length) throws IOException {
        return file.read(offset, bytes, at, length);
    }

    public byte[] wavHeader() {
        long data = samples() * 2;
        ByteBuffer b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        b.put(new byte[] {'R', 'I', 'F', 'F'})
                .putInt((int) (36 + data))
                .put(new byte[] {'W', 'A', 'V', 'E', 'f', 'm', 't', ' '})
                .putInt(16)
                .putShort((short) 1)
                .putShort((short) 1)
                .putInt(RATE)
                .putInt(RATE * 2)
                .putShort((short) 2)
                .putShort((short) 16)
                .put(new byte[] {'d', 'a', 't', 'a'})
                .putInt((int) data);
        return b.array();
    }

    public static long repair(File path, SecretKey key) throws IOException {
        try (ChunkedFile f = new ChunkedFile(path, false, key, true)) {
            f.verifyAll();
            if ((f.length() & 1) != 0) throw new IOException("Неверная длина аудио");
            return f.length() / 2;
        }
    }

    @Override
    public synchronized void close() throws IOException {
        if (closed) return;
        closed = true;
        if (scratch != null) Arrays.fill(scratch, (byte) 0);
        scratch = null;
        file.close();
    }
}
