package dev.pocketllama.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.util.Arrays;
import java.util.zip.*;

/**
 * Installs the bundled interpreter and search packages. Callers hold the runtime's file lock. The
 * destination is private program storage only. No media, history or user documents live here.
 */
public final class RuntimeFiles {
    public interface Check {
        void run() throws Exception;
    }

    private RuntimeFiles() {}

    public static void directory(File dir) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory())
            throw new IOException("Не удалось подготовить файлы приложения");
    }

    public static String stamp(InputStream input) throws IOException {
        String id = new String(read(input, 256), StandardCharsets.US_ASCII).trim();
        if (!id.matches("[0-9a-f]{64}")) throw new IOException("Invalid runtime identifier");
        return id;
    }

    public static boolean ready(File marker, String stamp) throws IOException {
        return marker.isFile()
                && marker.length() == 64
                && stamp.equals(
                        new String(Files.readAllBytes(marker.toPath()), StandardCharsets.US_ASCII));
    }

    public static byte[] read(InputStream input, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] block = new byte[Math.max(1, Math.min(8192, max))];
        int n;
        while ((n = input.read(block)) != -1) {
            if (out.size() + n > max) throw new IOException("Oversized runtime file");
            out.write(block, 0, n);
        }
        return out.toByteArray();
    }

    /** Only replace changed launchers. Never let a reader observe a partly written script. */
    public static void refresh(File target, byte[] value) throws IOException {
        if (target.isFile()
                && target.length() == value.length
                && Arrays.equals(value, Files.readAllBytes(target.toPath()))) return;
        File part = new File(target.getParentFile(), target.getName() + ".part");
        try {
            Files.write(part.toPath(), value);
            publish(part, target);
        } finally {
            part.delete();
        }
    }

    public static void install(InputStream input, File target, Check check) throws Exception {
        File part = new File(target.getParentFile(), target.getName() + ".part");
        try {
            try (OutputStream out = new FileOutputStream(part)) {
                byte[] block = new byte[65536];
                int n;
                while ((n = input.read(block)) != -1) {
                    check.run();
                    out.write(block, 0, n);
                }
            }
            check.run();
            publish(part, target);
        } finally {
            part.delete();
        }
    }

    /**
     * Restore into a private scratch directory. A cancelled or invalid update leaves the last
     * complete tree usable. For search the identifier covers all raw ZIP bytes, including the
     * central directory. For video it covers the distribution lock, not the ZIP.
     */
    public static void unpack(
            InputStream source,
            File target,
            String required,
            long limit,
            String archiveDigest,
            Check check)
            throws Exception {
        File staging = new File(target.getParentFile(), target.getName() + ".part");
        remove(staging);
        directory(staging);
        try {
            try (DigestInputStream input =
                            new DigestInputStream(
                                    new BufferedInputStream(source, 65536), Digests.sha256());
                    ZipInputStream zip = new ZipInputStream(input)) {
                input.on(archiveDigest != null);
                extract(zip, staging, limit, check);
                if (archiveDigest != null) {
                    byte[] rest = new byte[16384];
                    while (input.read(rest) != -1) check.run();
                    if (!archiveDigest.equals(Digests.hex(input.getMessageDigest().digest())))
                        throw new IOException("Invalid runtime archive checksum");
                }
            }
            if (!new File(staging, required).isFile())
                throw new IOException("Incomplete runtime archive");
            check.run();
            remove(target);
            publish(staging, target);
        } finally {
            if (staging.exists()) remove(staging);
        }
    }

    private static void extract(ZipInputStream zip, File root, long limit, Check check)
            throws Exception {
        long total = 0;
        byte[] block = new byte[65536];
        String prefix = root.getCanonicalPath() + File.separator;
        ZipEntry entry;
        while ((entry = zip.getNextEntry()) != null) {
            check.run();
            File file = new File(root, entry.getName());
            if (!file.getCanonicalPath().startsWith(prefix))
                throw new IOException("Invalid runtime path");
            if (entry.isDirectory()) {
                directory(file);
                continue;
            }
            directory(file.getParentFile());
            try (OutputStream out = new FileOutputStream(file)) {
                int n;
                while ((n = zip.read(block)) != -1) {
                    check.run();
                    total += n;
                    if (total > limit) throw new IOException("Oversized runtime archive");
                    out.write(block, 0, n);
                }
            }
        }
    }

    private static void publish(File part, File target) throws IOException {
        try {
            Files.move(
                    part.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void remove(File target) throws IOException {
        if (!Files.isSymbolicLink(target.toPath()) && target.isDirectory()) {
            File[] children = target.listFiles();
            if (children != null) for (File child : children) remove(child);
        }
        Files.deleteIfExists(target.toPath());
    }
}
