package dev.pocketllama.models;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Optional arguments select verified local archives, or --network for a real HTTPS range resume. */
public final class TinyAsrPackTests {
    private static int assertions;
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        assertions++;
    }

    private static void flip(File target) throws Exception {
        try (RandomAccessFile f = new RandomAccessFile(target, "rw")) {
            int value = f.read();
            f.seek(0);
            f.write(value ^ 1);
        }
    }

    private static void install(TinyAsrPack p, File root) throws Exception {
        p.install(root, new VerifiedDownload(), (n, total, stage) -> {
            if (n < 0 || n > total || total != p.bytes) throw new AssertionError("Invalid progress");
        }, () -> {});
        check(p.checked(root, () -> {}).length() == p.plainBytes, "installed bytes");
        check(!p.archive(root).exists() && !p.partial(root).exists(), "cache cleanup");
    }

    private static void verify(TinyAsrPack p, File root, Path archives, boolean first) throws Exception {
        Path part = p.partial(root).toPath();
        if (archives != null) {
            Path src = archives.resolve(p.filename + ".gz");
            Files.copy(src, part);
            if (first) {
                flip(part.toFile());
                try {
                    install(p, root);
                    throw new AssertionError("corrupt archive accepted");
                } catch (IOException expected) {
                    check(!p.installed(root) && !Files.exists(part), "reject corrupt archive");
                }
                Files.copy(src, part);
                try {
                    p.install(root, new VerifiedDownload(), (n, total, stage) -> {}, () -> {
                        if (p.archive(root).isFile()) throw new InterruptedException();
                    });
                    throw new AssertionError("ignored cancellation");
                } catch (InterruptedException expected) {
                    check(p.offset(root) == p.bytes && !p.installed(root), "resume from verified gzip");
                }
            }
        } else {
            try {
                p.install(root, new VerifiedDownload(), (n, total, stage) -> {
                    if (n >= 1000000 && n < total) throw new InterruptedException();
                }, () -> {});
                throw new AssertionError("no pause");
            } catch (InterruptedException expected) {
                check(p.offset(root) > 0 && p.offset(root) < p.bytes && !p.installed(root), "resume offset");
            }
        }
        install(p, root);
        if (first) {
            flip(p.target(root));
            try {
                p.checked(root, () -> {});
                throw new AssertionError("corrupt weights accepted");
            } catch (IOException expected) {
                check(!p.installed(root), "reject corrupt raw file");
            }
        }
        p.remove(root);
        check(!p.installed(root) && p.offset(root) == 0, "remove pack");
        System.out.println("Verified " + p.id);
    }

    public static void main(String[] args) throws Exception {
        Set<String> codes = new HashSet<>(), ids = new HashSet<>();
        Path dir = Files.createTempDirectory("tinyasr-test");
        try {
            for (TinyAsrPack p : TinyAsrPack.ALL) {
                check(p.url.equals(TinyAsrPack.ORIGIN + "/resolve/" + TinyAsrPack.REVISION +
                        "/models/" + p.filename + ".gz"), "pinned URL");
                check(ids.add(p.id) && TinyAsrPack.byId(p.id) == p, "pack lookup");
                check(p.sha256.matches("[0-9a-f]{64}") && p.digest.matches("[0-9a-f]{64}"), "hashes");
                for (String code : p.languages)
                    check(codes.add(code) && TinyAsrPack.forLanguage(code) == p, "language lookup");
                if (args.length == 0) continue;
                if ("--network".equals(args[0])) {
                    if (p.languages.contains("tr")) verify(p, dir.toFile(), null, true);
                } else verify(p, dir.toFile(), Path.of(args[0]), ids.size() == 1);
            }
            check(codes.size() == 38 && ids.size() == 18, "coverage incl. traditional Chinese");
            check(TinyAsrPack.forLanguage("../ru") == null && TinyAsrPack.byId("ru") == null, "allowlist");
        } finally {
            try (var files = Files.list(dir)) {
                for (Path file : files.toList()) Files.deleteIfExists(file);
            }
            Files.delete(dir);
        }
        System.out.println("PASS " + assertions + " TinyASR pack checks");
    }
}
