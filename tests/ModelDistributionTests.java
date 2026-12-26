import com.sun.net.httpserver.*;

import dev.pocketllama.models.*;

import org.json.*;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;

public final class ModelDistributionTests {
    static int checks;

    static void check(boolean v, String why) {
        if (!v) throw new AssertionError(why);
        checks++;
    }

    interface Work {
        void run() throws Exception;
    }

    static void rejects(Work w, String why) throws Exception {
        try {
            w.run();
        } catch (Exception e) {
            checks++;
            return;
        }
        throw new AssertionError(why);
    }

    static String hash(byte[] b) throws Exception {
        StringBuilder s = new StringBuilder();
        for (byte x : MessageDigest.getInstance("SHA-256").digest(b))
            s.append(String.format("%02x", x & 255));
        return s.toString();
    }

    static byte[] signed(JSONObject data, PrivateKey key) throws Exception {
        byte[] p = data.toString().getBytes(StandardCharsets.UTF_8);
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(key);
        s.update(p);
        return new JSONObject()
                .put("payload", Base64.getEncoder().encodeToString(p))
                .put("signature", Base64.getEncoder().encodeToString(s.sign()))
                .toString()
                .getBytes(StandardCharsets.UTF_8);
    }

    private static void catalogMemory(ModelCatalog catalog) {
        long mib = 1024L * 1024, gib = 1024 * mib;
        ModelCatalog.Entry fast = catalog.entries.get(0), balanced = catalog.entries.get(1);
        Set<String> all = new HashSet<>();
        for (ModelCatalog.Entry entry : catalog.entries) all.add(entry.id);
        ModelCatalog.Memory galaxy =
                new ModelCatalog.Memory(7180 * mib, 8 * gib, 4 * gib, 300 * mib, false, false);
        check(catalog.recommend(galaxy, 22, all) == balanced, "8 GB Galaxy with headroom");
        check(catalog.recommend(galaxy, 22, Set.of(fast.id)) == fast, "less storage");
        check(catalog.recommend(galaxy, 22, Set.of()) == null, "no model fits disk");
        check(catalog.recommend(galaxy, 21, all) == null, "application version bound");
        ModelCatalog.Memory small =
                new ModelCatalog.Memory(3584 * mib, 4 * gib, 2 * gib, 200 * mib, false, false);
        check(
                catalog.recommend(small, 22, all) == fast && !small.compatible(balanced),
                "OEM 4 GiB with reserved memory");
        check(
                catalog.recommend(
                                new ModelCatalog.Memory(4 * gib, 0, 2 * gib, 0, false, false),
                                22,
                                all)
                        == fast,
                "older Android uses kernel total");
        check(
                catalog.recommend(
                                new ModelCatalog.Memory(3584 * mib, 0, 2 * gib, 0, false, false),
                                22,
                                all)
                        == null,
                "do not guess a higher tier without an Android report");
        check(
                catalog.recommend(
                                new ModelCatalog.Memory(3 * gib, 4 * gib, 2 * gib, 0, false, false),
                                22,
                                all)
                        == null,
                "no unsupported recommendation");
        check(
                catalog.recommend(
                                new ModelCatalog.Memory(4 * gib, 8 * gib, 4 * gib, 0, false, false),
                                22,
                                all)
                        == fast,
                "virtual memory cannot qualify for a larger model");
        check(
                catalog.recommend(
                                new ModelCatalog.Memory(12 * gib, 0, gib, 0, false, false), 22, all)
                        == null,
                "working set must fit even for fast tier");
        check(
                catalog.recommend(
                                new ModelCatalog.Memory(12 * gib, 0, 8 * gib, 0, true, false),
                                22,
                                all)
                        == null,
                "Android low memory suppresses recommendations");
        check(
                catalog.recommend(
                                new ModelCatalog.Memory(8 * gib, 0, 4 * gib, 0, false, true),
                                22,
                                all)
                        == fast,
                "Android low-RAM device preference");
        check(
                catalog.recommend(
                                new ModelCatalog.Memory(
                                        8 * gib, 0, 3500 * mib, 900 * mib, false, false),
                                22,
                                all)
                        == fast,
                "threshold can exceed catalog reserve");
        check(
                catalog.recommend(
                                new ModelCatalog.Memory(
                                        8 * gib,
                                        0,
                                        balanced.workingBytes + 512 * mib,
                                        0,
                                        false,
                                        false),
                                22,
                                all)
                        == balanced,
                "exact margin");
        check(
                catalog.recommend(
                                new ModelCatalog.Memory(
                                        8 * gib,
                                        0,
                                        balanced.workingBytes + 512 * mib - 1,
                                        0,
                                        false,
                                        false),
                                22,
                                all)
                        == fast,
                "one byte below margin");
        check(
                catalog.recommend(
                                new ModelCatalog.Memory(12 * gib, 0, 10 * gib, 0, false, false),
                                22,
                                all)
                        == balanced,
                "largest tier always stays explicit");
    }

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]), tmp = Files.createTempDirectory("pocket-download-test-");
        byte[] envelope =
                Files.readAllBytes(
                        root.resolve("app/src/main/assets/model-catalog/catalog.signed.json"));
        String publicKey =
                Files.readString(root.resolve("app/src/main/assets/model-catalog/bundled-key.txt"));
        ModelCatalog catalog = ModelCatalog.verify(envelope, publicKey);
        check(catalog.entries.size() == 5, "five pinned models");
        String updateKey = Files.readString(root.resolve("app/src/main/assets/model-catalog/public-key.txt"));
        rejects(() -> ModelCatalog.verify(envelope, updateKey), "snapshot cannot authorize downloads of new catalogs");
        ModelCatalog.Entry liquid = catalog.entries.get(3), gemma = catalog.entries.get(4);
        check(liquid.architecture.equals("lfm3") && liquid.manualOnly
                        && liquid.license.equals("LFM Open License v1.0"), "LFM3 requires manual selection");
        check(gemma.architecture.equals("gemma4") && gemma.manualOnly
                        && gemma.license.equals("Apache-2.0"), "Gemma 4 text model");
        ModelCatalog.Memory room = new ModelCatalog.Memory(12L << 30, 0, 9L << 30, 0, false, false);
        check(catalog.recommend(room, 46, Set.of(liquid.id, gemma.id)) == null,
                "manual candidates do not replace recommendations");
        catalogMemory(catalog);
        JSONObject bad = new JSONObject(new String(envelope, StandardCharsets.UTF_8));
        byte[] payload = Base64.getDecoder().decode(bad.getString("payload"));
        payload[payload.length / 2] ^= 1;
        bad.put("payload", Base64.getEncoder().encodeToString(payload));
        rejects(
                () ->
                        ModelCatalog.verify(
                                bad.toString().getBytes(StandardCharsets.UTF_8), publicKey),
                "tampered payload");
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(3072);
        KeyPair pair = gen.generateKeyPair();
        String testPublic = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        JSONObject source =
                new JSONObject(Files.readString(root.resolve("distribution/model-catalog.json")));
        check(source.similar(new JSONObject(new String(
                        Base64.getDecoder().decode(new JSONObject(new String(envelope, StandardCharsets.UTF_8))
                                .getString("payload")), StandardCharsets.UTF_8))),
                "signed snapshot matches reviewed model list");
        JSONObject duplicate = new JSONObject(source.toString());
        duplicate.getJSONArray("models").put(duplicate.getJSONArray("models").getJSONObject(0));
        rejects(
                () -> ModelCatalog.verify(signed(duplicate, pair.getPrivate()), testPublic),
                "duplicate ID");
        JSONObject insecure = new JSONObject(source.toString());
        insecure.getJSONArray("models")
                .getJSONObject(0)
                .put("url", "http://example.org/model.gguf");
        rejects(
                () -> ModelCatalog.verify(signed(insecure, pair.getPrivate()), testPublic),
                "plain HTTP catalogue model");
        JSONObject traversal = new JSONObject(source.toString());
        traversal.getJSONArray("models").getJSONObject(0).put("filename", "../bad.gguf");
        rejects(
                () -> ModelCatalog.verify(signed(traversal, pair.getPrivate()), testPublic),
                "path traversal");
        rejects(
                () -> ModelCatalog.verify(new byte[ModelCatalog.MAX_BYTES + 1], publicKey),
                "bounded catalog");
        byte[] bytes = new byte[600000];
        new Random(19).nextBytes(bytes);
        String sha = hash(bytes);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final int[] requests = {0};
        final String[] range = {""};
        server.createContext(
                "/model",
                e -> {
                    try {
                        requests[0]++;
                        String h = e.getRequestHeaders().getFirst("Range");
                        range[0] = h;
                        int offset =
                                h == null ? 0 : Integer.parseInt(h.substring(6, h.length() - 1));
                        if (offset > 0)
                            e.getResponseHeaders()
                                    .set(
                                            "Content-Range",
                                            "bytes "
                                                    + offset
                                                    + "-"
                                                    + (bytes.length - 1)
                                                    + "/"
                                                    + bytes.length);
                        e.sendResponseHeaders(offset > 0 ? 206 : 200, bytes.length - offset);
                        e.getResponseBody().write(bytes, offset, bytes.length - offset);
                    } finally {
                        e.close();
                    }
                });
        server.createContext(
                "/cut",
                e -> {
                    try {
                        e.sendResponseHeaders(200, bytes.length);
                        e.getResponseBody().write(bytes, 0, 200000);
                    } finally {
                        e.close();
                    }
                });
        server.createContext(
                "/ignore",
                e -> {
                    try {
                        e.sendResponseHeaders(200, bytes.length);
                        e.getResponseBody().write(bytes);
                    } finally {
                        e.close();
                    }
                });
        server.createContext(
                "/wrong",
                e -> {
                    try {
                        e.getResponseHeaders()
                                .set(
                                        "Content-Range",
                                        "bytes 0-" + (bytes.length - 1) + "/" + bytes.length);
                        e.sendResponseHeaders(206, bytes.length);
                        e.getResponseBody().write(bytes);
                    } finally {
                        e.close();
                    }
                });
        server.createContext(
                "/relative",
                e -> {
                    try {
                        e.getResponseHeaders().set("Location", "/model");
                        e.sendResponseHeaders(302, -1);
                    } finally {
                        e.close();
                    }
                });
        server.createContext(
                "/bad-location",
                e -> {
                    try {
                        e.getResponseHeaders().set("Location", "file:///invalid");
                        e.sendResponseHeaders(302, -1);
                    } finally {
                        e.close();
                    }
                });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        try {
            File part = tmp.resolve("partial").toFile(),
                    target = tmp.resolve("model.gguf").toFile();
            rejects(
                    () ->
                            new VerifiedDownload()
                                    .transfer(
                                            base + "/cut",
                                            bytes.length,
                                            sha,
                                            part,
                                            target,
                                            (a, b, c) -> {},
                                            () -> {}),
                    "interrupted connection");
            check(
                    part.length() == 200000 && !target.exists(),
                    "partial kept and never exposed as installed");
            new VerifiedDownload()
                    .transfer(
                            base + "/model",
                            bytes.length,
                            sha,
                            part,
                            target,
                            (a, b, c) -> {},
                            () -> {});
            check(
                    Arrays.equals(Files.readAllBytes(target.toPath()), bytes),
                    "range resume contents");
            check("bytes=200000-".equals(range[0]), "resume offset");
            check(!part.exists(), "atomic publication removes part");
            int before = requests[0];
            new VerifiedDownload()
                    .transfer(
                            base + "/model",
                            bytes.length,
                            sha,
                            part,
                            target,
                            (a, b, c) -> {},
                            () -> {});
            check(requests[0] == before, "installed model not downloaded again");
            target.delete();
            Files.write(part.toPath(), Arrays.copyOf(bytes, 123456));
            new VerifiedDownload()
                    .transfer(
                            base + "/ignore",
                            bytes.length,
                            sha,
                            part,
                            target,
                            (a, b, c) -> {},
                            () -> {});
            check(
                    Arrays.equals(Files.readAllBytes(target.toPath()), bytes),
                    "server ignoring Range restarts safely");
            target.delete();
            Files.write(part.toPath(), Arrays.copyOf(bytes, 123456));
            rejects(
                    () ->
                            new VerifiedDownload()
                                    .transfer(
                                            base + "/wrong",
                                            bytes.length,
                                            sha,
                                            part,
                                            target,
                                            (a, b, c) -> {},
                                            () -> {}),
                    "incorrect content range");
            check(part.length() == 123456 && !target.exists(), "bad range cannot append");
            Files.write(target.toPath(), "old model".getBytes(StandardCharsets.UTF_8));
            Files.delete(part.toPath());
            rejects(
                    () ->
                            new VerifiedDownload()
                                    .transfer(
                                            base + "/model",
                                            bytes.length,
                                            "0".repeat(64),
                                            part,
                                            target,
                                            (a, b, c) -> {},
                                            () -> {}),
                    "wrong checksum");
            check(!part.exists(), "corrupted part removed");
            check(
                    Files.readString(target.toPath()).equals("old model"),
                    "failed update preserves old target");
            target.delete();
            VerifiedDownload cancel = new VerifiedDownload();
            rejects(
                    () ->
                            cancel.transfer(
                                    base + "/model",
                                    bytes.length,
                                    sha,
                                    part,
                                    target,
                                    (a, b, c) -> cancel.cancel(),
                                    () -> {}),
                    "user pause");
            check(part.length() > 0 && !target.exists(), "paused transfer retained");
            new VerifiedDownload()
                    .transfer(
                            base + "/model",
                            bytes.length,
                            sha,
                            part,
                            target,
                            (a, b, c) -> {},
                            () -> {});
            check(
                    Arrays.equals(Files.readAllBytes(target.toPath()), bytes),
                    "resume after user pause");
            target.delete();
            Files.write(part.toPath(), bytes);
            before = requests[0];
            new VerifiedDownload()
                    .transfer(
                            base + "/model",
                            bytes.length,
                            sha,
                            part,
                            target,
                            (a, b, c) -> {},
                            () -> {});
            check(requests[0] == before, "crash after final byte needs only verification");
            // A catalog entry can have the right hash yet a mismatched architecture.
            byte[] old = "last known good".getBytes(StandardCharsets.UTF_8);
            Files.write(target.toPath(), old);
            final int[] verified = {0};
            rejects(
                    () ->
                            new VerifiedDownload()
                                    .transfer(
                                            base + "/relative",
                                            bytes.length,
                                            sha,
                                            part,
                                            target,
                                            (a, b, c) -> {},
                                            () -> {},
                                            candidate -> {
                                                check(
                                                        candidate.equals(part)
                                                                && candidate.length()
                                                                        == bytes.length,
                                                        "validate the complete unpublished file");
                                                verified[0]++;
                                                throw new IOException("incompatible model");
                                            }),
                    "architecture rejection");
            check(
                    verified[0] == 1 && Arrays.equals(Files.readAllBytes(target.toPath()), old),
                    "architecture rejection retained previous model");
            before = requests[0];
            new VerifiedDownload()
                    .transfer(
                            base + "/model",
                            bytes.length,
                            sha,
                            part,
                            target,
                            (a, b, c) -> {},
                            () -> {},
                            candidate -> verified[0]++);
            check(
                    verified[0] == 2 && requests[0] == before,
                    "recheck the complete candidate locally");
            rejects(
                    () ->
                            new VerifiedDownload()
                                    .transfer(
                                            base + "/model",
                                            bytes.length,
                                            sha,
                                            part,
                                            target,
                                            (a, b, c) -> {},
                                            () -> {},
                                            candidate -> {
                                                verified[0]++;
                                                throw new IOException("wrong existing model type");
                                            }),
                    "cache hit also checked");
            check(
                    verified[0] == 3 && target.length() == bytes.length,
                    "failed validation never deletes the existing file");
            rejects(
                    () ->
                            new VerifiedDownload()
                                    .transfer(
                                            base + "/model",
                                            bytes.length,
                                            sha,
                                            target,
                                            target,
                                            (a, b, c) -> {},
                                            () -> {}),
                    "same file for checkpoint and live model");
            Files.write(target.toPath(), old);
            rejects(
                    () ->
                            new VerifiedDownload()
                                    .transfer(
                                            base + "/bad-location",
                                            bytes.length,
                                            sha,
                                            part,
                                            target,
                                            (a, b, c) -> {},
                                            () -> {}),
                    "non-HTTP redirect rejected");
            rejects(
                    () ->
                            new VerifiedDownload()
                                    .transfer(
                                            "http://example.invalid/model",
                                            bytes.length,
                                            sha,
                                            part,
                                            target,
                                            (a, b, c) -> {},
                                            () -> {}),
                    "cleartext remote rejected");
            VerifiedDownload pauseBeforeMove = new VerifiedDownload();
            rejects(
                    () ->
                            pauseBeforeMove.transfer(
                                    base + "/model",
                                    bytes.length,
                                    sha,
                                    part,
                                    target,
                                    (a, b, c) -> {},
                                    () -> {},
                                    candidate -> pauseBeforeMove.cancel()),
                    "cancel between parse and publish");
            check(
                    Arrays.equals(Files.readAllBytes(target.toPath()), old)
                            && part.length() == bytes.length,
                    "pause retained both files before rename");
            final int[] reads = {0};
            rejects(
                    () ->
                            new VerifiedDownload()
                                    .sha256(
                                            part,
                                            () -> {
                                                if (++reads[0] == 2)
                                                    Files.write(
                                                            part.toPath(),
                                                            new byte[] {1},
                                                            StandardOpenOption.APPEND);
                                            }),
                    "file changed during verification");
            check(reads[0] >= 2, "changed during streaming");
        } finally {
            server.stop(0);
            try (var files = Files.walk(tmp)) {
                files.sorted(Comparator.reverseOrder())
                        .forEach(
                                p -> {
                                    try {
                                        Files.delete(p);
                                    } catch (Exception ignored) {
                                    }
                                });
            }
        }
        System.out.println("PASS: " + checks + " model distribution assertions");
    }
}
