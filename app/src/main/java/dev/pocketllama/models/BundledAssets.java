package dev.pocketllama.models;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;

/**
 * Installs files from a signed APK into one app-private model directory. The caller serializes
 * changes with ModelLease or the Pokka preparation lock. This is not a network download cache.
 */
public final class BundledAssets {
    @FunctionalInterface
    public interface Source {
        InputStream open(String name) throws IOException;
    }

    @FunctionalInterface
    public interface Check {
        void run() throws Exception;
    }

    @FunctionalInterface
    public interface Progress {
        void copied(long bytes) throws Exception;
    }

    public enum Validation {
        // Re-read cached contents before use.
        DIGEST,
        // Preserve the speech cache fast path. The private stamp is an install receipt,
        // not a fresh digest of the file. A changed manifest or newer file forces verification.
        INSTALL_RECEIPT
    }

    private final File root;
    private final Source source;
    private final Check check;
    private final long reserve;
    private final String storageError;
    private byte[] buffer;

    public BundledAssets(
            File root, Source source, Check check, long reserveBytes, String storageError) {
        this.root = root;
        this.source = source;
        this.check = check;
        this.reserve = reserveBytes;
        this.storageError = storageError;
    }

    public JSONObject manifest() throws Exception {
        check.run();
        try (InputStream input = source.open("manifest.json")) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int count;
            while ((count = input.read(buf)) != -1) {
                if (bytes.size() + count > 128 * 1024) throw invalid();
                bytes.write(buf, 0, count);
            }
            return new JSONObject(bytes.toString("UTF-8"));
        }
    }

    public File install(JSONObject entry, Validation mode) throws Exception {
        return install(entry, mode, null);
    }

    public File install(JSONObject entry, Validation mode, Progress progress) throws Exception {
        check.run();
        String name = entry.getString("name"), expected = entry.getString("sha256");
        long size = entry.getLong("bytes");
        if (size <= 0 || !expected.matches("[0-9a-f]{64}")) throw invalid();
        File target = resolve(name);
        File parent = target.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory())
            throw new IOException(storageError);
        boolean useStamp = mode == Validation.INSTALL_RECEIPT;
        File stamp = useStamp ? resolve(name + ".ok") : null;
        if (target.isFile() && target.length() == size) {
            if (useStamp && receipt(target, stamp, expected)) return target;
            try (InputStream cached = new FileInputStream(target)) {
                if (expected.equals(transfer(cached, null, size, null))) {
                    if (useStamp) writeReceipt(stamp, expected);
                    return target;
                }
            }
        }

        File partial = resolve(name + ".part");
        // An interrupted installation may have left a large partial file on this volume.
        Files.deleteIfExists(partial.toPath());
        if (parent.getUsableSpace() - reserve < size) throw new IOException(storageError);
        try {
            try (InputStream input = source.open(name);
                    FileOutputStream output = new FileOutputStream(partial)) {
                if (!expected.equals(transfer(input, output, size, progress))) throw invalid();
                output.getFD().sync();
            }
            check.run();
            if (useStamp) Files.deleteIfExists(stamp.toPath());
            Files.move(
                    partial.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            if (useStamp) writeReceipt(stamp, expected);
            return target;
        } finally {
            partial.delete();
        }
    }

    private File resolve(String name) throws IOException {
        for (String part : name.split("/", -1)) {
            if (!part.matches("[a-zA-Z0-9._-]+") || part.equals(".") || part.equals(".."))
                throw invalid();
        }
        File path = new File(root, name);
        if (!path.getCanonicalPath().startsWith(root.getCanonicalPath() + File.separator))
            throw invalid();
        return path;
    }

    private static boolean receipt(File file, File stamp, String expected) throws IOException {
        if (!stamp.isFile() || stamp.length() != 64 || stamp.lastModified() < file.lastModified())
            return false;
        byte[] bytes = Files.readAllBytes(stamp.toPath());
        return expected.equals(new String(bytes, StandardCharsets.US_ASCII));
    }

    private static void writeReceipt(File stamp, String expected) throws IOException {
        try (FileOutputStream file = new FileOutputStream(stamp)) {
            file.write(expected.getBytes(StandardCharsets.US_ASCII));
            file.getFD().sync();
        }
    }

    private String transfer(
            InputStream input, FileOutputStream output, long expected, Progress progress)
            throws Exception {
        if (buffer == null) buffer = new byte[128 * 1024];
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        long remaining = expected, last = 0;
        int n;
        while ((n = input.read(buffer)) != -1) {
            check.run();
            if (n > remaining) throw invalid();
            digest.update(buffer, 0, n);
            if (output != null) output.write(buffer, 0, n);
            remaining -= n;
            if (progress != null) {
                long now = System.nanoTime();
                if (last == 0 || remaining == 0 || now - last > 700_000_000L) {
                    progress.copied(expected - remaining);
                    last = now;
                    check.run();
                }
            }
        }
        if (remaining != 0) throw invalid();
        StringBuilder hex = new StringBuilder(64);
        for (byte b : digest.digest()) {
            hex.append(Character.forDigit((b & 255) >>> 4, 16));
            hex.append(Character.forDigit(b & 15, 16));
        }
        return hex.toString();
    }

    private static IOException invalid() {
        return new IOException("Проверка пакета моделей не прошла");
    }
}
