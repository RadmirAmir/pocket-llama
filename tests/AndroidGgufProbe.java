package dev.pocketllama;

import android.content.Context;
import android.util.Log;

import dev.pocketllama.bench.GgufRead;
import dev.pocketllama.core.GgufMetadata;
import dev.pocketllama.core.GgufReader;

import java.io.File;
import java.lang.reflect.Method;

/** Test APK only. Timing is diagnostic. Field parity is the release gate. */
public final class AndroidGgufProbe {
    public static void run(Context context, boolean compare) throws Exception {
        Method before =
                compare
                        ? Class.forName("dev.pocketllama.core.LegacyGgufReader")
                                .getMethod("read", File.class)
                        : null;
        File file = File.createTempFile("synth", "gguf", context.getCacheDir());
        try {
            GgufRead.fixture(file, 1024);
            GgufReader.read(file);
            if (compare) before.invoke(null, file);
            GgufRead.fixture(file, 151936);
            for (int i = 0; i < (compare ? 3 : 1); i++) {
                long baseline = 0;
                GgufMetadata legacy = null;
                if (compare && i % 2 == 0) {
                    long start = System.nanoTime();
                    legacy = (GgufMetadata) before.invoke(null, file);
                    baseline = System.nanoTime() - start;
                }
                long start = System.nanoTime();
                GgufMetadata result = GgufReader.read(file);
                long elapsed = System.nanoTime() - start;
                if (compare && i % 2 != 0) {
                    start = System.nanoTime();
                    legacy = (GgufMetadata) before.invoke(null, file);
                    baseline = System.nanoTime() - start;
                }
                if (!result.architecture().equals("qwen3")
                        || result.fileBytes != file.length()
                        || result.number("embedding_length", 0) != 2048
                        || result.values.size() != 3
                        || !"qwen2".equals(result.values.get("tokenizer.ggml.pre")))
                    throw new AssertionError("metadata");
                if (compare && !result.values.equals(legacy.values))
                    throw new AssertionError("different fields");
                Log.i(
                        "PocketVaultTest",
                        "PASS synthetic GGUF bytes="
                                + file.length()
                                + " trial="
                                + i
                                + " baseline_us="
                                + baseline / 1000
                                + " window_us="
                                + elapsed / 1000);
            }
        } finally {
            file.delete();
        }
    }
}
