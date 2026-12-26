package dev.pocketllama.core;

import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Bounded GGUF v2/v3 metadata reader. Skip tokenizer strings inside a small window so a vocabulary
 * does not cost a seek and a file stat for each token.
 */
public final class GgufReader {
    private static final int WINDOW = 32 * 1024;
    private final FileChannel file;
    private final long length;
    private final ByteBuffer data = ByteBuffer.allocate(WINDOW).order(ByteOrder.LITTLE_ENDIAN);
    private long base;

    private GgufReader(FileChannel file) throws IOException {
        this.file = file;
        length = file.size();
        data.limit(0);
    }

    public static GgufMetadata read(File file) throws IOException {
        try (FileInputStream stream = new FileInputStream(file)) {
            return new GgufReader(stream.getChannel()).metadata();
        }
    }

    private GgufMetadata metadata() throws IOException {
        if (u32() != 0x46554747L) throw new IOException("Файл не GGUF");
        long version = u32();
        if (version != 2 && version != 3) throw new IOException("Нужна GGUF v2 или v3");
        long tensors = count(), entries = count();
        if (entries > 100_000 || tensors > 10_000_000)
            throw new IOException("Некорректный заголовок GGUF");
        Map<String, Object> result = new HashMap<>();
        long retained = 0;
        for (long i = 0; i < entries; i++) {
            String key = string(16_384);
            boolean keep = wanted(key);
            Object v = value((int) u32(), keep);
            if (keep && v != null) {
                // Bound cumulative storage as well as each individual field. A model can
                // supply many distinct architecture prefixes with a recognized suffix.
                retained +=
                        key.length()
                                + 64L
                                + (v instanceof String
                                        ? ((String) v).length()
                                        : v instanceof boolean[] ? ((boolean[]) v).length : 0);
                if (retained > 2 * 1024 * 1024)
                    throw new IOException("Некорректный заголовок GGUF");
                result.put(key, v);
            }
        }
        if (!(result.get("general.architecture") instanceof String) || tensors == 0)
            throw new IOException("GGUF не содержит модель");
        GgufMetadata meta = new GgufMetadata(length, result);
        if (meta.splitCount() != 1)
            throw new IOException(
                    "MVP поддерживает единый GGUF; объедините split-файлы через llama-gguf-split"
                        + " --merge");
        // Upstream validates the tensor descriptors and payload during model loading.
        return meta;
    }

    private static boolean wanted(String key) {
        return key.equals("general.architecture")
                || key.equals("general.name")
                || key.equals("general.type")
                || key.equals("general.license")
                || key.equals("gemma-embedding.context_length")
                || key.equals("gemma-embedding.pooling_type")
                || key.equals("split.count")
                || key.equals("general.file_type")
                || key.equals("tokenizer.ggml.pre")
                || key.equals("clip.has_vision_encoder")
                || key.equals("clip.has_audio_encoder")
                || key.endsWith(".block_count")
                || key.endsWith(".embedding_length")
                || key.endsWith(".attention.head_count")
                || key.endsWith(".attention.head_count_kv")
                || key.endsWith(".attention.key_length")
                || key.endsWith(".attention.value_length")
                || key.endsWith(".full_attention_interval")
                || key.endsWith(".attention.recurrent_layers")
                || key.endsWith(".ssm.conv_kernel")
                || key.endsWith(".ssm.inner_size")
                || key.endsWith(".ssm.state_size")
                || key.endsWith(".ssm.group_count")
                || key.endsWith(".nextn_predict_layers");
    }

    private Object value(int type, boolean keep) throws IOException {
        if (!keep) {
            int width = fixedWidth(type);
            if (width > 0) {
                skip(width);
                return null;
            }
        }
        switch (type) {
            case 0:
                return Byte.toUnsignedInt(require(1).get());
            case 1:
                return require(1).get();
            case 2:
                return require(2).getShort() & 0xffffL;
            case 3:
                return (long) require(2).getShort();
            case 4:
                return u32();
            case 5:
                return (long) require(4).getInt();
            case 6:
                return require(4).getFloat();
            case 7:
                return require(1).get() != 0;
            case 8:
                if (keep) return string(65_536);
                skip(count());
                return null;
            case 9:
                return array(keep);
            case 10:
            case 11:
                return require(8).getLong();
            case 12:
                return require(8).getDouble();
            default:
                throw new IOException("Неизвестный тип GGUF: " + type);
        }
    }

    private Object array(boolean keep) throws IOException {
        int element = (int) u32();
        long n = count();
        if (n > 16_777_216L) throw new IOException("Слишком большой metadata array");
        if (keep && element == 7 && n <= 1024) {
            boolean[] mask = new boolean[(int) n];
            for (int i = 0; i < mask.length; i++) mask[i] = require(1).get() != 0;
            return mask;
        }
        int width = fixedWidth(element);
        if (width > 0) skip(n * width);
        else if (element == 8) {
            for (long i = 0; i < n; i++) skip(count());
        } else throw new IOException("Неизвестный тип GGUF array");
        return null;
    }

    private static int fixedWidth(int type) {
        if (type == 0 || type == 1 || type == 7) return 1;
        if (type == 2 || type == 3) return 2;
        if (type >= 4 && type <= 6) return 4;
        if (type >= 10 && type <= 12) return 8;
        return -1;
    }

    private long u32() throws IOException {
        return Integer.toUnsignedLong(require(4).getInt());
    }

    private long count() throws IOException {
        long n = require(8).getLong();
        if (n < 0) throw new IOException("GGUF integer overflow");
        return n;
    }

    private String string(int cap) throws IOException {
        long n = count();
        if (n > cap || n > remaining()) throw new IOException("Некорректная GGUF string");
        byte[] bytes = new byte[(int) n];
        for (int i = 0; i < bytes.length; ) {
            require(1);
            int part = Math.min(bytes.length - i, data.remaining());
            data.get(bytes, i, part);
            i += part;
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private long remaining() {
        return length - base - data.position();
    }

    private void skip(long n) throws IOException {
        if (n <= data.remaining()) {
            data.position(data.position() + (int) n);
        } else {
            if (n > remaining()) throw new EOFException("Обрезанные GGUF metadata");
            base += data.position() + n;
            data.limit(0);
        }
    }

    // Fixed-width fields are at most eight bytes. When one straddles windows,
    // restart at its first byte. Reads never grow with the file or tensor size.
    private ByteBuffer require(int n) throws IOException {
        if (data.remaining() >= n) return data;
        if (n > remaining()) throw new EOFException("Обрезанные GGUF metadata");
        if (Thread.currentThread().isInterrupted())
            throw new InterruptedIOException("Чтение отменено");
        base += data.position();
        data.clear();
        data.limit((int) Math.min(WINDOW, length - base));
        while (data.position() < n) {
            if (file.read(data, base + data.position()) <= 0)
                throw new EOFException("Обрезанные GGUF metadata");
        }
        data.flip();
        return data;
    }
}
