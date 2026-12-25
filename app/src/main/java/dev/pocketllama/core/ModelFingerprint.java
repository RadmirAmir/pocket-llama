package dev.pocketllama.core;

import java.io.File;
import java.io.IOException;
import java.util.function.BooleanSupplier;

/** Constant-memory identity check. Never reads model bytes into the diagnostic log. */
public final class ModelFingerprint {
    private ModelFingerprint() {}

    public static String sha256(File file, BooleanSupplier cancelled) throws IOException {
        return Digests.file(
                file,
                () -> {
                    if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted())
                        throw new IOException("Проверка GGUF остановлена");
                });
    }

    public static String reference(String sha256) {
        switch (sha256) {
            case "ec2d5801640099e97d8d7e8003ad4d81f336e757811f03a26173dddf386602fd":
                return "openbmb/MiniCPM5-2B-GGUF · Q4_K_M";
            case "967d467b5a73f2def7f339f8ad724a984fe1caa323006577cd9c26adb755f0de":
                return "bartowski/MiniCPM5-2B-GGUF · Q4_K_M";
            case "3f50d5f830873c22d33558f69eb2c34aa59858f37e7a58a982aae88bb38ebe88":
                return "bartowski/Qwen_Qwen3.5-2B-GGUF · Q5_K_M";
            default:
                return "Версия GGUF определяется по SHA256; отсутствие в списке не означает"
                           + " повреждение";
        }
    }
}
