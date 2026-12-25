package dev.pocketllama.bench;

import dev.pocketllama.core.GgufMetadata;
import dev.pocketllama.core.GgufReader;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

/**
 * Synthetic GGUF metadata only. No tensor data or external model required. Per-process first and
 * repeat parses. File creation is outside the timed interval.
 */
public final class GgufRead {
    static void word(DataOutputStream out, int n) throws IOException {
        out.writeInt(Integer.reverseBytes(n));
    }

    static void count(DataOutputStream out, long n) throws IOException {
        out.writeLong(Long.reverseBytes(n));
    }

    static void string(DataOutputStream out, String text) throws IOException {
        byte[] value = text.getBytes(StandardCharsets.UTF_8);
        count(out, value.length);
        out.write(value);
    }

    public static void fixture(File file, int size) throws IOException {
        try (DataOutputStream out =
                new DataOutputStream(new BufferedOutputStream(new FileOutputStream(file)))) {
            word(out, 0x46554747);
            word(out, 3);
            count(out, 1);
            count(out, 6);
            string(out, "general.architecture");
            word(out, 8);
            string(out, "qwen3");
            string(out, "tokenizer.ggml.tokens");
            word(out, 9);
            word(out, 8);
            count(out, size);
            for (int i = 0; i < size; i++) string(out, (i % 2 == 0 ? "пример" : "token") + i);
            string(out, "tokenizer.ggml.token_type");
            word(out, 9);
            word(out, 5);
            count(out, size);
            for (int i = 0; i < size; i++) word(out, i % 3);
            string(out, "tokenizer.ggml.merges");
            word(out, 9);
            word(out, 8);
            count(out, size);
            for (int i = 0; i < size; i++) string(out, "a b" + i);
            string(out, "qwen3.embedding_length");
            word(out, 4);
            word(out, 2048);
            string(out, "tokenizer.ggml.pre");
            word(out, 8);
            string(out, "qwen2");
        }
    }

    // A second mode runs on a local GGUF. Print only a parity checksum, never its metadata.
    private static void existing(File model, int runs) throws Exception {
        for (int i = 0; i < runs; i++) {
            long start = System.nanoTime();
            GgufMetadata meta = GgufReader.read(model);
            long elapsed = System.nanoTime() - start;
            java.util.Map<String, Object> fields = new java.util.TreeMap<>(meta.values);
            fields.replaceAll(
                    (key, value) ->
                            value instanceof boolean[]
                                    ? java.util.Arrays.toString((boolean[]) value)
                                    : value);
            byte[] digest =
                    java.security.MessageDigest.getInstance("SHA-256")
                            .digest(fields.toString().getBytes(StandardCharsets.UTF_8));
            System.out.printf(
                    Locale.ROOT,
                    "{\"case\":\"metadata\",\"trial\":%d,\"size\":%d,\"fields\":%d,\"checksum\":\"%s\",\"ms\":%.3f}%n",
                    i,
                    meta.fileBytes,
                    fields.size(),
                    java.util.Base64.getEncoder().encodeToString(digest),
                    elapsed / 1e6);
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length >= 2 && "--file".equals(args[0])) {
            existing(new File(args[1]), args.length > 2 ? Integer.parseInt(args[2]) : 3);
            return;
        }
        int tokens = args.length > 0 ? Integer.parseInt(args[0]) : 151_936;
        int runs = args.length > 1 ? Integer.parseInt(args[1]) : 3;
        File file = Files.createTempFile("gguf-metadata-", ".tmp").toFile();
        try {
            fixture(file, tokens);
            for (int i = 0; i < runs; i++) {
                long start = System.nanoTime();
                GgufMetadata meta = GgufReader.read(file);
                long elapsed = System.nanoTime() - start;
                if (meta.fileBytes != file.length()
                        || meta.values.size() != 3
                        || !meta.architecture().equals("qwen3")
                        || meta.number("embedding_length", 0) != 2048
                        || !"qwen2".equals(meta.values.get("tokenizer.ggml.pre")))
                    throw new AssertionError("metadata after arrays");
                System.out.printf(
                        Locale.ROOT,
                        "{\"case\":\"gguf\",\"trial\":%d,\"size\":%d,\"tokens\":%d,\"ms\":%.3f}%n",
                        i,
                        file.length(),
                        tokens,
                        elapsed / 1e6);
            }
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }
}
