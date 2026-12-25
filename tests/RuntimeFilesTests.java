import dev.pocketllama.core.Digests;
import dev.pocketllama.core.RuntimeFiles;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.*;

public final class RuntimeFilesTests {
    private static final String ENTRY = "searx/__init__.py";
    private static int checks;

    private static void ok(boolean value, String message) {
        if (!value) throw new AssertionError(message);
        checks++;
    }

    static byte[] zip(String name, byte[] data) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry(name));
            zip.write(data);
            zip.closeEntry();
            for (int i = 0; i < 100; i++) {
                zip.putNextEntry(new ZipEntry("pkg/" + i));
                zip.write(i);
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    static void reject(Path dir, byte[] raw, long max, String hash, RuntimeFiles.Check check)
            throws Exception {
        try {
            RuntimeFiles.unpack(
                    new ByteArrayInputStream(raw), dir.toFile(), ENTRY, max, hash, check);
            throw new AssertionError("invalid install");
        } catch (IOException | InterruptedException expected) {
            ok(Files.readString(dir.resolve(ENTRY)).equals("previous"), "previous tree intact");
            ok(!Files.exists(dir.resolveSibling("packages.part")), "staging removed");
        }
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("pack-runtime-");
        try {
            Path packages = root.resolve("packages");
            Files.createDirectories(packages.resolve("searx"));
            Files.writeString(packages.resolve(ENTRY), "previous");
            byte[] payload = new byte[250000];
            new Random(132).nextBytes(payload);
            byte[] raw = zip(ENTRY, payload);
            String hash = Digests.hex(Digests.sha256().digest(raw));
            RuntimeFiles.Check safe = () -> {};
            reject(packages, raw, 500000, "0".repeat(64), safe);
            reject(packages, raw, 249999, hash, safe);
            reject(packages, zip("../outside", payload), 500000, null, safe);
            ok(!root.resolve("outside").toFile().exists(), "entry cannot escape scratch");
            reject(packages, zip("wrong", payload), 500000, null, safe);
            AtomicInteger reads = new AtomicInteger();
            reject(
                    packages,
                    raw,
                    500000,
                    hash,
                    () -> {
                        if (reads.incrementAndGet() == 5) throw new InterruptedException();
                    });
            ok(reads.get() == 5, "cancel checked while expanding entry");
            RuntimeFiles.unpack(
                    new ByteArrayInputStream(raw), packages.toFile(), ENTRY, 500000, hash, safe);
            ok(
                    Arrays.equals(Files.readAllBytes(packages.resolve(ENTRY)), payload),
                    "payload published after complete digest");
            ok(!Files.exists(root.resolve("packages.part")), "no leftover directory");
            Path program = root.resolve("server.py");
            Files.writeString(program, "one");
            RuntimeFiles.refresh(program.toFile(), "two".getBytes(StandardCharsets.UTF_8));
            ok(Files.readString(program).equals("two"), "same-length program refreshed");
            try {
                RuntimeFiles.install(
                        new ByteArrayInputStream(payload),
                        program.toFile(),
                        () -> {
                            throw new InterruptedException();
                        });
                throw new AssertionError();
            } catch (InterruptedException expected) {
                ok(
                        Files.readString(program).equals("two")
                                && !Files.exists(root.resolve("server.py.part")),
                        "cancelled file copied privately");
            }
            try {
                RuntimeFiles.read(new ByteArrayInputStream(payload), 0);
                throw new AssertionError();
            } catch (IOException expected) {
                checks++;
            }
            byte[] marker = (hash + "\n").getBytes(StandardCharsets.US_ASCII);
            ok(RuntimeFiles.stamp(new ByteArrayInputStream(marker)).equals(hash), "marker trimmed");
            RuntimeFiles.refresh(program.toFile(), hash.getBytes(StandardCharsets.US_ASCII));
            ok(RuntimeFiles.ready(program.toFile(), hash), "matching current marker");
            ok(
                    !RuntimeFiles.ready(program.toFile(), "0".repeat(64)),
                    "changed runtime reinstalled");
            System.out.println("PASS: " + checks + " private runtime archive checks");
        } finally {
            try (java.util.stream.Stream<Path> files = Files.walk(root)) {
                for (Path path : files.sorted(Comparator.reverseOrder()).toArray(Path[]::new))
                    Files.delete(path);
            }
        }
    }
}
