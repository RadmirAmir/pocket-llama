package dev.pocketllama.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Lowercase SHA-256 identifiers for model files and content checkpoints. */
public final class Digests {
    private Digests() {}

    public static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public interface Check<E extends Exception> {
        void run() throws E;
    }

    /** Bounded scan of a stable file. The caller owns cancellation and resource policy. */
    public static <E extends Exception> String file(File file, Check<E> check)
            throws IOException, E {
        check.run();
        MessageDigest digest = sha256();
        long size = file.length(), modified = file.lastModified(), read = 0;
        try (FileInputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[1024 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) {
                check.run();
                digest.update(buffer, 0, count);
                read += count;
            }
        }
        check.run();
        if (read != size || file.length() != size || file.lastModified() != modified)
            throw new IOException("Файл GGUF изменился во время проверки");
        return hex(digest.digest());
    }

    public static String text(String value) {
        return hex(sha256().digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    public static String hex(byte[] bytes) {
        char[] result = new char[bytes.length * 2];
        int index = 0;
        for (byte b : bytes) {
            result[index++] = Character.forDigit((b >>> 4) & 15, 16);
            result[index++] = Character.forDigit(b & 15, 16);
        }
        return new String(result);
    }
}
