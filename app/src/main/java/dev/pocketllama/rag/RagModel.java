package dev.pocketllama.rag;

import dev.pocketllama.core.Digests;
import dev.pocketllama.core.GgufMetadata;
import dev.pocketllama.core.GgufReader;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;

/** A single 300M EmbeddingGemma profile. A quantization change changes the vector space. */
final class RagModel {
    static final long MAX_BYTES = 1536L * 1024 * 1024;
    private static final long RESERVE = 256L * 1024 * 1024;
    // general.file_type follows llama_ftype. Unknown future variants keep a generic label.
    private static final String[] FORMATS = {
        "F32", "F16", "Q4_0", "Q4_1", "GGUF", "GGUF", "GGUF", "Q8_0", "Q5_0", "Q5_1",
        "Q2_K", "Q3_K_S", "Q3_K_M", "Q3_K_L", "Q4_K_S", "Q4_K_M", "Q5_K_S", "Q5_K_M",
        "Q6_K", "IQ2_XXS", "IQ2_XS", "Q2_K_S", "IQ3_XS", "IQ3_XXS", "IQ1_S", "IQ4_NL",
        "IQ3_S", "IQ3_M", "IQ2_S", "IQ2_M", "IQ4_XS", "IQ1_M", "BF16"
    };
    final String sha, filename, version, format;
    final long bytes;
    final boolean custom;

    RagModel(String sha, long bytes, String pinnedSha, String pinnedName, String format) throws IOException {
        if (!sha.matches("[0-9a-f]{64}") || bytes < 1 || bytes > MAX_BYTES
                || !format.matches("[A-Z0-9_]{2,10}"))
            throw new IOException("Повторите установку модели поиска");
        this.sha = sha;
        this.bytes = bytes;
        this.format = format;
        custom = !pinnedSha.equals(sha);
        // Neither a provider filename nor an untrusted GGUF label is used as a local path.
        filename = custom ? "custom-" + sha + ".gguf" : pinnedName;
        // Preserve v1 databases and checkpoints for the exact original download.
        version = custom ? RagText.VERSION + ":" + sha : RagText.VERSION;
    }

    String receipt() {
        return custom ? "custom:" + sha + ":" + bytes + ":" + format : sha;
    }

    static RagModel restore(String receipt, RagModel pinned) throws IOException {
        if (receipt.equals(pinned.sha)) return pinned; // Existing v1 receipt.
        if (!receipt.matches("custom:[0-9a-f]{64}:[0-9]{1,10}:[A-Z0-9_]{2,10}"))
            throw new IOException("Повторите установку модели поиска");
        String[] parts = receipt.split(":");
        return new RagModel(parts[1], Long.parseLong(parts[2]), pinned.sha, pinned.filename, parts[3]);
    }

    static String validate(File file) throws IOException {
        if (file.length() < 1 || file.length() > MAX_BYTES)
            throw new IOException("Допустимый размер GGUF для поиска — до 1,5 ГиБ");
        GgufMetadata meta = GgufReader.read(file);
        if (!"gemma-embedding".equals(meta.architecture())
                || !"model".equals(meta.values.getOrDefault("general.type", "model"))
                || meta.number("block_count", 0) != 24
                || meta.number("attention.head_count", 0) != 3
                || meta.number("attention.head_count_kv", 0) != 1
                || meta.number("embedding_length", 0) != RagText.DIMENSIONS
                || meta.number("context_length", 0) != 2048
                || meta.number("pooling_type", -1) != 1)
            throw new IOException("Нужна EmbeddingGemma 300M в одном GGUF (768, mean, 2048)");
        // Locally converted weights may omit the tag. Acceptance of the Gemma terms
        // is mandatory for every installation, including those without a tag.
        if (!"gemma".equalsIgnoreCase(String.valueOf(meta.values.getOrDefault("general.license", "gemma"))))
            throw new IOException("Проверьте лицензию модели. Нужна EmbeddingGemma с условиями Gemma");
        Object type = meta.values.get("general.file_type");
        long id = type instanceof Number ? ((Number) type).longValue() : -1;
        return id >= 0 && id < FORMATS.length ? FORMATS[(int) id] : "GGUF";
    }

    interface Progress {
        void update(long done, long total) throws Exception;
    }

    static String copy(InputStream in, long total, File staging, RagText.Check check, Progress progress)
            throws Exception {
        if (total == 0 || total < -1 || total > MAX_BYTES)
            throw new IOException("Допустимый размер GGUF для поиска — до 1,5 ГиБ");
        File directory = staging.getParentFile();
        if (total > 0 && total > directory.getUsableSpace() - RESERVE)
            throw new IOException("Недостаточно места для модели и рабочего запаса");
        MessageDigest hash = Digests.sha256();
        long done = 0, next = 0;
        byte[] buffer = new byte[256 * 1024];
        try (FileOutputStream out = new FileOutputStream(staging)) {
            while (true) {
                check.run();
                int n = in.read(buffer);
                if (n < 0) break;
                if (n == 0) continue;
                for (int i = 0; i < n && done + i < 4; i++) {
                    if (buffer[i] != "GGUF".charAt((int) done + i))
                        throw new IOException("Файл не GGUF");
                }
                if (done + n > MAX_BYTES || (total > 0 && done + n > total))
                    throw new IOException("Размер модели изменился или превышает 1,5 ГиБ");
                if (n > directory.getUsableSpace() - RESERVE)
                    throw new IOException("Недостаточно места для модели и рабочего запаса");
                out.write(buffer, 0, n);
                hash.update(buffer, 0, n);
                done += n;
                long now = System.nanoTime();
                if (next == 0 || now >= next) {
                    progress.update(done, total);
                    next = now + 250_000_000L;
                }
            }
            if (done < 24 || (total > 0 && done != total))
                throw new IOException("Файл модели неполный");
            out.getFD().sync();
        }
        check.run();
        progress.update(done, done);
        return Digests.hex(hash.digest());
    }
}
