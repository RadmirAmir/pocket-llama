package dev.pocketllama.rag;

import dev.pocketllama.core.Digests;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** Host tests for the metadata gate, bounded SAF stream and vector-cache identity. */
public final class RagModelTests {
    private static int checks;

    private static void check(boolean valid) {
        if (!valid) throw new AssertionError("Failed check " + checks);
        checks++;
    }

    private static void reject(RagText.Check operation) throws Exception {
        try {
            operation.run();
            throw new AssertionError("Invalid model accepted");
        } catch (IOException expected) {
            checks++;
        }
    }

    private static void string(ByteBuffer out, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        out.putLong(bytes.length).put(bytes);
    }

    // Header only. The Android import additionally requires a real llama.cpp embedding.
    private static byte[] header(String key, Object value) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("general.architecture", "gemma-embedding");
        values.put("general.type", "model");
        values.put("general.license", "gemma");
        values.put("general.file_type", 7);
        values.put("gemma-embedding.context_length", 2048);
        values.put("gemma-embedding.embedding_length", 768);
        values.put("gemma-embedding.block_count", 24);
        values.put("gemma-embedding.attention.head_count", 3);
        values.put("gemma-embedding.attention.head_count_kv", 1);
        values.put("gemma-embedding.pooling_type", 1);
        values.put(key, value);
        ByteBuffer out = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(0x46554747).putInt(3).putLong(314).putLong(values.size());
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            string(out, entry.getKey());
            if (entry.getValue() instanceof String) {
                out.putInt(8);
                string(out, (String) entry.getValue());
            } else {
                out.putInt(4).putInt((Integer) entry.getValue());
            }
        }
        return Arrays.copyOf(out.array(), out.position());
    }

    private static void metadata(File candidate) throws Exception {
        for (Map.Entry<Integer, String> type : Map.of(7, "Q8_0", 2, "Q4_0", 15, "Q4_K_M", 32, "BF16").entrySet()) {
            Files.write(candidate.toPath(), header("general.file_type", type.getKey()));
            check(type.getValue().equals(RagModel.validate(candidate)));
        }
        Map<String, Object> invalid = Map.of(
                "general.architecture", "gemma3",
                "general.license", "unknown",
                "general.type", "adapter",
                "gemma-embedding.context_length", 512,
                "gemma-embedding.embedding_length", 384,
                "gemma-embedding.pooling_type", 2,
                "gemma-embedding.block_count", 12,
                "gemma-embedding.attention.head_count", 32,
                "gemma-embedding.attention.head_count_kv", 16,
                "split.count", 2);
        for (Map.Entry<String, Object> entry : invalid.entrySet()) {
            Files.write(candidate.toPath(), header(entry.getKey(), entry.getValue()));
            reject(() -> RagModel.validate(candidate));
        }
        Files.write(candidate.toPath(), new byte[]{71, 71, 85, 70});
        reject(() -> RagModel.validate(candidate));
    }

    private static void streams(File candidate) throws Exception {
        byte[] data = header("general.file_type", 2);
        for (long size : new long[]{data.length, -1}) {
            long[] last = new long[2];
            String sha = RagModel.copy(new ByteArrayInputStream(data) {
                @Override public int read(byte[] bytes, int offset, int n) {
                    return super.read(bytes, offset, Math.min(n, 2)); // split GGUF magic
                }
            }, size, candidate, () -> {}, (done, total) -> {
                last[0] = done;
                last[1] = total;
            });
            check(sha.equals(Digests.hex(Digests.sha256().digest(data))));
            check(Arrays.equals(data, Files.readAllBytes(candidate.toPath())));
            check(last[0] == data.length && last[1] == data.length);
        }
        for (long size : new long[]{-2, 0, data.length - 1, data.length + 1, RagModel.MAX_BYTES + 1})
            reject(() -> RagModel.copy(new ByteArrayInputStream(data), size, candidate,
                    () -> {}, (done, total) -> {}));
        reject(() -> RagModel.copy(new ByteArrayInputStream(new byte[64]), -1, candidate,
                () -> {}, (done, total) -> {}));
        try {
            RagModel.copy(new ByteArrayInputStream(data), -1, candidate,
                    () -> { throw new InterruptedException(); }, (done, total) -> {});
            throw new AssertionError("cancelled import returned successfully");
        } catch (InterruptedException expected) {
            checks++;
        }
    }

    private static void identities() throws Exception {
        String sha = "a".repeat(64);
        RagModel original = new RagModel(sha, 100, sha, "default.gguf", "Q8_0");
        RagModel custom = new RagModel("b".repeat(64), 100, sha, "default.gguf", "Q4_K_M");
        RagModel other = new RagModel("c".repeat(64), 100, sha, "default.gguf", "Q4_K_M");
        check(!original.custom && original.version.equals(RagText.VERSION));
        check(original.receipt().equals(sha) && RagModel.restore(sha, original) == original);
        RagModel restored = RagModel.restore(custom.receipt(), original);
        check(restored.format.equals("Q4_K_M") && restored.version.equals(custom.version));
        reject(() -> RagModel.restore("custom:../bad:100:Q8_0", original));
        check(custom.custom && !custom.version.equals(original.version));
        check(!custom.filename.equals(other.filename));
        for (String prompt : new String[]{RagText.queryPrompt("hello"), RagText.documentPrompt("a", "b")})
            check(!RagText.hash(custom.version + "\n" + prompt).equals(
                    RagText.hash(other.version + "\n" + prompt)));
        reject(() -> new RagModel("../../outside", 1, sha, "default.gguf", "Q8_0"));
    }

    public static void main(String[] args) throws Exception {
        File candidate = Files.createTempFile("rag-model-test", ".gguf").toFile();
        try {
            metadata(candidate);
            streams(candidate);
            identities();
            System.out.println("PASS: " + checks + " embedding import and cache checks");
        } finally {
            Files.deleteIfExists(candidate.toPath());
        }
    }
}
