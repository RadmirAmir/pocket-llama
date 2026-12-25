import dev.pocketllama.core.GgufMetadata;
import dev.pocketllama.core.GgufReader;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

public final class GgufReaderTests {
    static int checks;

    static void check(boolean ok) {
        if (!ok) throw new AssertionError("check " + (checks + 1));
        checks++;
    }

    static void reject(File file) throws Exception {
        try {
            GgufReader.read(file);
            throw new AssertionError("accepted invalid metadata");
        } catch (IOException expected) {
            checks++;
        }
    }

    static void word(DataOutputStream out, int n) throws IOException {
        out.writeInt(Integer.reverseBytes(n));
    }

    static void count(DataOutputStream out, long n) throws IOException {
        out.writeLong(Long.reverseBytes(n));
    }

    static void string(DataOutputStream out, String text) throws IOException {
        byte[] value = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        count(out, value.length);
        out.write(value);
    }

    static void key(DataOutputStream out, String key, int type) throws IOException {
        string(out, key);
        word(out, type);
    }

    static void header(DataOutputStream out, int version, int entries) throws IOException {
        word(out, 0x46554747);
        word(out, version);
        count(out, 1);
        count(out, entries);
        key(out, "general.architecture", 8);
        string(out, "qwen35");
    }

    static void fixture(File file, int offset, int version) throws Exception {
        try (DataOutputStream out =
                new DataOutputStream(new BufferedOutputStream(new FileOutputStream(file)))) {
            header(out, version, 12);
            key(out, "tokenizer.ggml.tokens", 9);
            word(out, 8);
            count(out, 3);
            int pad = offset - out.size() - 8;
            count(out, pad);
            out.write(new byte[pad]);
            string(out, "Привет 😀");
            string(out, "");
            key(out, "general.name", 8);
            string(out, "я".repeat(32768));
            key(out, "tokenizer.ggml.scores", 9);
            word(out, 6);
            count(out, 20001);
            out.write(new byte[20001 * 4]);
            key(out, "qwen35.attention.recurrent_layers", 9);
            word(out, 7);
            count(out, 3);
            out.write(new byte[] {1, 0, 1});
            key(out, "qwen35.embedding_length", 4);
            word(out, -1);
            key(out, "qwen35.ssm.inner_size", 3);
            out.writeShort(0xffff);
            key(out, "qwen35.block_count", 2);
            out.writeShort(0xffff);
            key(out, "qwen35.attention.head_count", 5);
            word(out, -43);
            key(out, "qwen35.attention.head_count_kv", 11);
            count(out, 25);
            key(out, "clip.has_vision_encoder", 7);
            out.write(1);
            key(out, "tokenizer.ggml.pre", 8);
            string(out, "русский + english");
        }
    }

    public static void main(String[] args) throws Exception {
        Path path = Files.createTempFile("gguf-window-", ".tmp");
        File file = path.toFile();
        try {
            for (int n = -9; n <= 9; n++) {
                fixture(file, 32768 + n, n < 0 ? 2 : 3);
                GgufMetadata m = GgufReader.read(file);
                check(m.architecture().equals("qwen35"));
                check(m.fileBytes == file.length());
                check(m.values.size() == 10);
                check(m.number("embedding_length", 0) == 0xffffffffL);
                check(m.number("ssm.inner_size", 0) == -1);
                check(m.number("block_count", 0) == 65535);
                check(m.number("attention.head_count", 0) == -43);
                check(m.number("attention.head_count_kv", 0) == 25);
                check(Boolean.TRUE.equals(m.values.get("clip.has_vision_encoder")));
                check("я".repeat(32768).equals(m.values.get("general.name")));
                check(
                        Arrays.equals(
                                (boolean[]) m.values.get("qwen35.attention.recurrent_layers"),
                                new boolean[] {true, false, true}));
                check("русский + english".equals(m.values.get("tokenizer.ggml.pre")));
            }
            try (RandomAccessFile out = new RandomAccessFile(file, "rw")) {
                for (long end :
                        new long[] {
                            file.length() - 1,
                            169032,
                            98765,
                            65537,
                            65536,
                            65535,
                            32769,
                            32768,
                            32767,
                            120,
                            25,
                            1,
                            0
                        }) {
                    out.setLength(end);
                    reject(file);
                }
            }
            for (int type : new int[] {-1, 9, 8, 300, 1}) {
                try (DataOutputStream out = new DataOutputStream(new FileOutputStream(file))) {
                    header(out, 3, 2);
                    key(out, "tokenizer.ggml.tokens", 9);
                    word(out, type);
                    count(out, 1);
                    if (type == 8) count(out, Long.MAX_VALUE);
                }
                reject(file);
            }
            try (DataOutputStream out = new DataOutputStream(new FileOutputStream(file))) {
                header(out, 3, 36);
                for (int i = 0; i < 35; i++) {
                    key(out, "field" + i + ".block_count", 8);
                    string(out, "a".repeat(65536));
                }
            }
            reject(file);
            Thread.currentThread().interrupt();
            try {
                reject(file);
            } finally {
                Thread.interrupted();
            }
            System.out.println(
                    "PASS " + checks + " GGUF window, skip, size and cancellation checks");
        } finally {
            Files.deleteIfExists(path);
        }
    }
}
