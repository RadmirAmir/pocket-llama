package dev.pocketllama.security;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Version 1 authenticated, append-only media. All I/O and the single plaintext cache are
 * serialized.
 */
public final class ChunkedFile implements AutoCloseable {
    public static final int BLOCK = 65536, HEADER = 84;
    private static final byte[] MAGIC = {'P', 'K', 'A', 'U', 'D', 'I', 'O', 1};
    private static final int IV_BYTES = 12, TAG_BYTES = 16;
    private static final int OVERHEAD = Integer.BYTES + IV_BYTES + TAG_BYTES;
    private final RandomAccessFile file;
    private final boolean writable;
    private final byte[] binding;
    private final byte[] id = new byte[16];
    private SecretKey dataKey;

    // Cumulative plaintext boundaries. Every record adds the same fixed overhead,
    // including short checkpoints. No boxed values or separate table of file offsets.
    private long[] starts = new long[16];
    private int blocks;
    private byte[] pending;
    private int used;
    private int cached = -1;
    private byte[] cache, encryptedBlock;

    public ChunkedFile(File path, boolean create, SecretKey master) throws IOException {
        this(path, create, master, create);
    }

    public ChunkedFile(File path, boolean create, SecretKey master, boolean writable)
            throws IOException {
        this.writable = writable;
        String name = path.getName();
        name =
                name.matches("[a-f0-9-]{36}.*")
                        ? name.substring(0, 36)
                        : name.replaceFirst("\\.(part|pending)$", "");
        binding = name.getBytes(StandardCharsets.UTF_8);
        file = new RandomAccessFile(path, writable ? "rw" : "r");
        try {
            if (create) createHeader(master);
            else readHeader(master);
            long bytes = file.length();
            scan(bytes);
            long end = position(blocks);
            if (writable && bytes != end) {
                file.setLength(end);
                file.getFD().sync();
            }
        } catch (Exception e) {
            try {
                file.close();
            } catch (Exception close) {
                e.addSuppressed(close);
            }
            throw failure(e);
        }
    }

    private void createHeader(SecretKey master) throws Exception {
        SecureRandom random = new SecureRandom();
        random.nextBytes(id);
        byte[] raw = new byte[32];
        try {
            random.nextBytes(raw);
            dataKey = new SecretKeySpec(raw, "AES");
            byte[] wrapped = encrypt(master, raw, raw.length, wrapAad());
            file.setLength(0);
            file.write(MAGIC);
            file.write(id);
            file.write(wrapped);
            file.getFD().sync();
        } finally {
            Arrays.fill(raw, (byte) 0);
        }
    }

    private void readHeader(SecretKey master) throws Exception {
        byte[] magic = new byte[MAGIC.length];
        file.readFully(magic);
        if (!Arrays.equals(magic, MAGIC))
            throw new IOException("Неизвестный формат защищённого аудио");
        file.readFully(id);
        byte[] wrapped = new byte[60];
        file.readFully(wrapped);
        byte[] raw = decrypt(master, wrapped, wrapped.length, wrapAad());
        try {
            if (raw.length != 32) throw new IOException("Ключ аудио повреждён");
            dataKey = new SecretKeySpec(raw, "AES");
        } finally {
            Arrays.fill(raw, (byte) 0);
        }
    }

    private long position(int i) {
        return HEADER + starts[i] + (long) OVERHEAD * i;
    }

    private void index(int size) {
        if (blocks + 1 == starts.length) starts = Arrays.copyOf(starts, starts.length * 2);
        starts[blocks + 1] = starts[blocks] + size;
        blocks++;
    }

    private void scan(long bytes) throws IOException {
        // Inspect a single snapshot. A torn last record is ignored for reads and
        // truncated only in writable repair mode, as in the original v1 reader.
        ByteBuffer size = ByteBuffer.allocate(Integer.BYTES);
        while (true) {
            long offset = position(blocks);
            if (bytes - offset < Integer.BYTES) return;
            file.seek(offset);
            file.readFully(size.array());
            int n = size.getInt(0);
            if (n <= 0 || n > BLOCK) throw new IOException("Повреждён блок аудио");
            if (bytes - offset < OVERHEAD + n) return;
            index(n);
        }
    }

    private byte[] wrapAad() {
        return ByteBuffer.allocate(id.length + binding.length + 8)
                .put(MAGIC)
                .put(id)
                .put(binding)
                .array();
    }

    private static byte[] encrypt(SecretKey key, byte[] plain, int length, byte[] aad)
            throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        cipher.updateAAD(aad);
        byte[] encrypted = cipher.doFinal(plain, 0, length);
        byte[] iv = cipher.getIV();
        if (iv.length != IV_BYTES || encrypted.length != length + TAG_BYTES)
            throw new IOException("Неверный формат защищённого аудио");
        byte[] out = new byte[IV_BYTES + encrypted.length];
        System.arraycopy(iv, 0, out, 0, IV_BYTES);
        System.arraycopy(encrypted, 0, out, IV_BYTES, encrypted.length);
        return out;
    }

    private static byte[] decrypt(SecretKey key, byte[] encrypted, int length, byte[] aad)
            throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, encrypted, 0, IV_BYTES));
        cipher.updateAAD(aad);
        return cipher.doFinal(encrypted, IV_BYTES, length - IV_BYTES);
    }

    private byte[] aad(long start, int size) {
        return ByteBuffer.allocate(32).put(id).putLong(start).putInt(size).putInt(1).array();
    }

    private void requireOpen() throws IOException {
        if (dataKey == null) throw new IOException("Файл закрыт");
    }

    public synchronized long length() {
        return starts[blocks] + used;
    }

    public synchronized void append(byte[] data, int offset, int n) throws IOException {
        requireOpen();
        if (!writable) throw new IOException("Только чтение");
        if (offset < 0 || n < 0 || offset > data.length - n)
            throw new IOException("Неверный буфер");
        if (n > 0 && pending == null) pending = new byte[BLOCK];
        while (n > 0) {
            int count = Math.min(n, BLOCK - used);
            System.arraycopy(data, offset, pending, used, count);
            used += count;
            offset += count;
            n -= count;
            if (used == BLOCK) flushBlock();
        }
    }

    private void flushBlock() throws IOException {
        if (used == 0) return;
        try {
            byte[] sealed = encrypt(dataKey, pending, used, aad(starts[blocks], used));
            file.seek(position(blocks));
            file.writeInt(used);
            file.write(sealed);
            index(used);
            Arrays.fill(pending, 0, used, (byte) 0);
            used = 0;
        } catch (Exception e) {
            throw failure(e);
        }
    }

    public synchronized void checkpoint() throws IOException {
        requireOpen();
        if (writable) {
            flushBlock();
            file.getFD().sync();
        }
    }

    private byte[] block(int i) throws IOException {
        if (cached == i) return cache;
        try {
            int n = (int) (starts[i + 1] - starts[i]);
            int sealedBytes = IV_BYTES + n + TAG_BYTES;
            if (encryptedBlock == null) encryptedBlock = new byte[IV_BYTES + BLOCK + TAG_BYTES];
            file.seek(position(i) + Integer.BYTES);
            file.readFully(encryptedBlock, 0, sealedBytes);
            byte[] plain = decrypt(dataKey, encryptedBlock, sealedBytes, aad(starts[i], n));
            if (cache != null) Arrays.fill(cache, (byte) 0);
            cache = plain;
            cached = i;
            return plain;
        } catch (Exception e) {
            throw failure(e);
        }
    }

    private int locate(long at) {
        if (cached >= 0 && starts[cached] <= at && at < starts[cached + 1]) return cached;
        int idx = Arrays.binarySearch(starts, 0, blocks, at);
        return idx >= 0 ? idx : -idx - 2;
    }

    public synchronized int read(long position, byte[] output, int offset, int n)
            throws IOException {
        requireOpen();
        if (position < 0 || offset < 0 || n < 0 || offset > output.length - n)
            throw new IOException("Неверное окно аудио");
        if (n == 0) return 0;
        if (position >= starts[blocks]) return -1;
        int count = (int) Math.min(n, starts[blocks] - position), done = 0;
        int best = locate(position);
        while (done < count) {
            byte[] data = block(best);
            int at = (int) (position - starts[best]),
                    take = Math.min(count - done, data.length - at);
            System.arraycopy(data, at, output, offset + done, take);
            done += take;
            position += take;
            best++;
        }
        return done;
    }

    public synchronized void verifyAll() throws IOException {
        requireOpen();
        for (int i = 0; i < blocks; i++) block(i);
    }

    public synchronized void close() throws IOException {
        if (dataKey == null) return;
        try {
            checkpoint();
        } finally {
            if (pending != null) Arrays.fill(pending, (byte) 0);
            if (cache != null) Arrays.fill(cache, (byte) 0);
            pending = null;
            cache = null;
            encryptedBlock = null;
            cached = -1;
            dataKey = null;
            file.close();
        }
    }

    private static IOException failure(Exception e) {
        return e instanceof IOException
                ? (IOException) e
                : new IOException("Проверка шифрованного аудио не пройдена", e);
    }
}
