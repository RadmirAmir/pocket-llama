package dev.pocketllama.models;

import com.sun.net.httpserver.HttpServer;
import dev.pocketllama.models.ModelDownloadService.Job;
import dev.pocketllama.models.ModelDownloadService.Transfers;
import org.json.*;

import java.io.*;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/** Host JVM with org.json before the Android 36 SDK stubs on the classpath. No Android callbacks. */
public final class ModelDownloadQueueTests {
    private static int assertions;

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        assertions++;
    }

    private static Job job(ModelCatalog.Entry entry, Path root) {
        return new Job(entry.id, entry, root.resolve(entry.sha256 + ".part").toFile());
    }

    private static void journal(Path dir, List<ModelCatalog.Entry> models) throws Exception {
        Path file = dir.resolve("job.json");
        Files.writeString(file, new JSONObject().put("id", models.get(0).id)
                .put("active", true).put("state", "downloading").put("done", 10)
                .put("total", 100).put("url", "https://untrusted.example/").toString());
        Transfers queue = new Transfers();
        queue.load(file.toFile());
        JSONObject old = queue.rows().getJSONObject(0);
        check(!old.getBoolean("active") && old.getString("state").equals("paused"), "paused legacy job");
        check(old.getLong("done") == 10 && !old.has("url"), "only display fields migrated");
        check(new JSONObject(Files.readString(file)).getInt("version") == 2, "journal migration persisted");
        check(queue.claim(0) == null, "restoring display state cannot authorize traffic");
        Job a = job(models.get(0), dir), b = job(models.get(1), dir);
        Job c = job(models.get(2), dir), d = job(models.get(3), dir);
        Files.write(a.part.toPath(), new byte[128]);
        a = job(models.get(0), dir);
        check(a.done == 128, "resume offset from disk");
        for (Job j : List.of(a, b, c, d)) queue.add(j, Long.MAX_VALUE);
        queue.add(job(models.get(0), dir), Long.MAX_VALUE);
        check(queue.rows().length() == 4, "duplicate id is idempotent");
        check(queue.claim(10) == a && queue.claim(20) == b, "FIFO");
        check(queue.claim(30) == null && queue.totals().waiting == 2, "never more than two");
        check(c.deadline == 0 && d.deadline == 0, "queue time does not consume a download timeout");
        check(queue.totals().total == a.total + b.total + c.total + d.total, "notification aggregation");
        queue.progress(a, 128, "Загружаем");
        queue.progress(b, b.total, "Проверяем файл");
        check(b.state.equals("verifying") && a.state.equals("downloading"), "independent status");
        queue.save();
        Transfers restored = new Transfers();
        restored.load(file.toFile());
        check(restored.totals().count == 0 && restored.claim(0) == null, "no background restart");
        JSONArray rows = restored.rows();
        for (int i = 0; i < rows.length(); i++)
            check(rows.getJSONObject(i).getString("state").equals("paused"), "interrupted and queued");
        queue.pause(c.id);
        check(!c.active() && !a.paused && !b.paused, "individual queued pause");
        queue.pause(a.id);
        check(a.paused && queue.claim(40) == null, "file owner must unwind before replacement");
        queue.finish(a, new IOException("canceled"));
        check(queue.claim(50) == d && d.deadline == b.deadline + 30, "dispatch after cleanup");
        check(ModelDownloadService.primary(queue.rows()).getString("id").equals(b.id), "poll active job");
        Job retry = job(models.get(0), dir);
        queue.add(retry, Long.MAX_VALUE);
        queue.progress(a, 200, "Загружаем");
        check(retry.state.equals("queued") && retry.done == 128, "stale callback ignored");
        queue.pause("");
        check(b.paused && d.paused && !retry.active(), "notification pause all");
        queue.finish(b, new InterruptedException());
        queue.finish(d, new InterruptedException());
        check(!ModelDownloadService.primary(queue.rows()).getBoolean("active"), "stop polling when idle");
        queue.save();
        check(!Files.exists(dir.resolve("job.json.tmp")), "atomic journal publication");
    }

    private static void disk(Path dir, List<ModelCatalog.Entry> models) throws Exception {
        Transfers queue = new Transfers();
        Job a = job(models.get(0), dir), b = job(models.get(1), dir);
        long free = VerifiedDownload.RESERVE + a.total - a.done + b.total - 1;
        queue.add(a, free);
        queue.add(b, free);
        check(a.active() && b.state.equals("error"), "reserve outstanding bytes without double spending");
        b = job(models.get(1), dir);
        queue.add(b, free + 1);
        check(b.active(), "exact shared reserve fits");
        Job collision = new Job("alias", a.entry, a.part);
        queue.add(collision, Long.MAX_VALUE);
        check(!collision.active(), "never write the same partial or target concurrently");
        queue.pause(null);
        check(queue.totals().count == 0, "queued pause all");
        Job failed = job(models.get(2), dir);
        queue.add(failed, Long.MAX_VALUE);
        queue.claim(0);
        queue.finish(failed, new IOException("https://example.org/?secret=123"));
        check(!failed.error.contains("secret"), "redacted server redirect");
    }

    private static void parallel(Path dir, List<ModelCatalog.Entry> models) throws Exception {
        ExecutorService http = Executors.newCachedThreadPool(), workers = Executors.newFixedThreadPool(2);
        CountDownLatch receiving = new CountDownLatch(2), unblock = new CountDownLatch(1);
        byte[] bytes = new byte[1024 * 1024];
        Arrays.fill(bytes, (byte) 41);
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(http);
        server.createContext("/model", exchange -> {
            try {
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes, 0, 65536);
                exchange.getResponseBody().flush();
                unblock.await(8, TimeUnit.SECONDS);
                exchange.getResponseBody().write(bytes, 65536, bytes.length - 65536);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        try {
            server.start();
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/model";
            Transfers queue = new Transfers();
            Job a = job(models.get(1), dir), b = job(models.get(2), dir);
            queue.add(a, Long.MAX_VALUE);
            queue.add(b, Long.MAX_VALUE);
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                Job run = queue.claim(0);
                futures.add(workers.submit(() -> {
                    try {
                        run.transfer.transfer(url, bytes.length, digest, run.part,
                                dir.resolve(run.id + ".gguf").toFile(),
                                (n, t, stage) -> {
                                    queue.progress(run, n, stage);
                                    receiving.countDown();
                                }, () -> {});
                        queue.finish(run, null);
                    } catch (Exception e) {
                        queue.finish(run, e);
                    }
                }));
            }
            check(receiving.await(5, TimeUnit.SECONDS), "two streams receive bytes at once");
            queue.pause(a.id);
            unblock.countDown();
            for (Future<?> future : futures) future.get(8, TimeUnit.SECONDS);
            check(a.state.equals("paused") && a.part.length() > 0, "first stream keeps partial");
            check(!Files.exists(dir.resolve(a.id + ".gguf")), "first stream stays private");
            check(b.state.equals("done") && !b.part.exists(), "second stream commits independently");
            check(Arrays.equals(Files.readAllBytes(dir.resolve(b.id + ".gguf")), bytes), "second file intact");
        } finally {
            unblock.countDown();
            server.stop(0);
            http.shutdownNow();
            workers.shutdownNow();
        }
    }

    private static void mixed(Path dir, List<ModelCatalog.Entry> models) throws Exception {
        Transfers queue = new Transfers();
        Job llm = job(models.get(0), dir);
        TinyAsrPack pack = TinyAsrPack.forLanguage("ru");
        Job speech = new Job(pack, dir.toFile());
        long free = VerifiedDownload.RESERVE + llm.reserve() + pack.bytes + pack.plainBytes;
        queue.add(llm, free);
        queue.add(speech, free - 1);
        check(!speech.active(), "reserve both compressed and installed bytes");
        speech = new Job(pack, dir.toFile());
        queue.add(speech, free);
        queue.add(new Job(TinyAsrPack.forLanguage("uk"), dir.toFile()), free);
        check(queue.totals().count == 2, "languages sharing one file use one job");
        check(queue.claim(0) == llm && queue.claim(0) == speech, "parallel LLM and ASR");
        queue.pause(llm.id);
        check(!speech.paused && llm.paused, "independent pause");
        queue.finish(llm, new InterruptedException());
        queue.finish(speech, null);
        check("done".equals(speech.state), "speech finished");
    }

    public static void main(String[] args) throws Exception {
        Path catalog = Path.of("distribution/play/model-catalog");
        List<ModelCatalog.Entry> models = ModelCatalog.verify(
                Files.readAllBytes(catalog.resolve("catalog.signed.json")),
                Files.readString(catalog.resolve("bundled-key.txt"))).entries;
        Path root = Files.createTempDirectory("model-queue-test");
        try {
            journal(root, models);
            disk(root, models);
            mixed(root, models);
            parallel(root, models);
        } finally {
            try (var files = Files.list(root)) {
                for (Path file : files.toList()) Files.deleteIfExists(file);
            }
            Files.delete(root);
        }
        System.out.println("PASS: " + assertions + " model queue checks");
    }
}
