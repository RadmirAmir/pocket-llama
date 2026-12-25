package dev.pocketllama.search;

import android.content.Context;

import dev.pocketllama.core.Digests;
import dev.pocketllama.core.LoopbackHttp;
import dev.pocketllama.core.RuntimeFiles;
import dev.pocketllama.inference.NativeProcess;
import dev.pocketllama.video.VideoRuntime;

import org.json.*;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Real bundled SearXNG in a killable CPython child; listener and caches live only during lookup.
 */
public final class WebSearch implements AutoCloseable {
    private final Context context;
    private final WebPrompt.Check access;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private volatile Process process;
    private volatile HttpURLConnection connection;
    private int port;
    private String token;
    private boolean watching;
    private final ScheduledExecutorService guardian =
            Executors.newSingleThreadScheduledExecutor(
                    r -> {
                        Thread t = new Thread(r, "pocket-search-guard");
                        t.setDaemon(true);
                        return t;
                    });

    public WebSearch(Context context, WebPrompt.Check access) {
        this.context = context.getApplicationContext();
        this.access = access;
    }

    private void check() throws Exception {
        if (cancelled.get() || Thread.currentThread().isInterrupted())
            throw new InterruptedException("Ответ остановлен");
        access.run();
    }

    public JSONObject search(String raw, String language) throws Exception {
        return search(raw, language, "auto");
    }

    private static final String START_ERROR =
            "Не удалось запустить встроенный SearXNG. Установите обновление Pocket";
    private static final Object INSTALL_LOCK = new Object();

    /** One child and its connection pools per agent turn. Close before answer generation. */
    public synchronized JSONObject search(String raw, String language, String mode)
            throws Exception {
        String query = WebQuery.validate(raw);
        check();
        try {
            watchAccess();
            ensureStarted();
            check();
            HttpURLConnection request = LoopbackHttp.open(port, "/search", token, 1500, 24000);
            connection = request;
            try {
                send(request, query, language, mode);
                int code = request.getResponseCode();
                if (code != 200) return failure(request, code, language);
                try (InputStream in = request.getInputStream()) {
                    return result(in, language);
                }
            } finally {
                connection = null;
                request.disconnect();
            }
        } catch (Exception e) {
            try {
                check();
            } finally {
                close();
            }
            throw e;
        }
    }

    private void watchAccess() {
        if (watching) return;
        watching = true;
        guardian.scheduleWithFixedDelay(
                () -> {
                    try {
                        check();
                    } catch (Exception e) {
                        cancel();
                    }
                },
                0,
                100,
                TimeUnit.MILLISECONDS);
    }

    private void send(HttpURLConnection request, String query, String language, String mode)
            throws Exception {
        byte[] body =
                new JSONObject()
                        .put("query", query)
                        .put("language", "en".equals(language) ? "en" : "ru")
                        .put("mode", mode)
                        .toString()
                        .getBytes(StandardCharsets.UTF_8);
        try {
            request.setRequestMethod("POST");
            request.setDoOutput(true);
            request.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            request.setFixedLengthStreamingMode(body.length);
            check();
            try (OutputStream out = request.getOutputStream()) {
                out.write(body);
            }
            check();
        } finally {
            Arrays.fill(body, (byte) 0);
        }
    }

    private JSONObject failure(HttpURLConnection request, int code, String language)
            throws Exception {
        JSONObject failure = new JSONObject();
        try (InputStream stream = request.getErrorStream()) {
            if (stream != null)
                failure =
                        new JSONObject(
                                new String(
                                        RuntimeFiles.read(stream, 8192), StandardCharsets.UTF_8));
        } catch (IOException | JSONException ignored) {
            /* Never echo server output. */
        }
        check();
        if (code != 502) throw new IOException(SearchErrors.describe(failure, language));
        String error =
                "search_internal_error".equals(failure.optString("error"))
                        ? "search_internal_error"
                        : "engines_unavailable";
        return new JSONObject()
                .put("sources", new JSONArray())
                .put("error", error)
                .put("noEvidence", true)
                .put("retryable", false)
                .put("message", SearchErrors.describe(failure, language))
                .put("diagnostics", SearchErrors.diagnostics(failure));
    }

    private JSONObject result(InputStream stream, String language) throws Exception {
        byte[] raw = RuntimeFiles.read(stream, 128 * 1024);
        try {
            check();
            JSONObject result = new JSONObject(new String(raw, StandardCharsets.UTF_8));
            JSONArray hits = result.getJSONArray("sources");
            if (hits.length() > 6) throw new IOException("Invalid SearXNG result");
            for (int i = 0; i < hits.length(); i++) {
                JSONObject hit = hits.getJSONObject(i);
                if (!WebQuery.publicUrl(hit.optString("url"))
                        || hit.optString("text").length() > 1200
                        || hit.optString("title").length() > 240
                        || hit.optString("published").length() > 80
                        || hit.optString("publisher").length() > 120)
                    throw new IOException("Invalid SearXNG source");
            }
            result.put("diagnostics", SearchErrors.diagnostics(result));
            if (hits.length() == 0) result.put("message", SearchErrors.describe(result, language));
            check();
            return result;
        } finally {
            Arrays.fill(raw, (byte) 0);
        }
    }

    private void ensureStarted() throws Exception {
        if (process != null && process.isAlive()) return;
        File base = prepare();
        check();
        VideoRuntime runtime = VideoRuntime.prepare(context, this::check);
        ProcessBuilder builder =
                runtime.pythonProcess(new File(base, "server.py"), Collections.emptyList());
        builder.environment().put("PYTHONPATH", new File(base, "packages").getAbsolutePath());
        builder.directory(base);
        check();
        Process child = builder.start();
        process = child;
        check();
        FutureTask<String> ready = new FutureTask<>(() -> readReady(child.getInputStream()));
        Thread reader = new Thread(ready, "pocket-search-ready");
        reader.setDaemon(true);
        reader.start();
        NativeProcess.discard(child.getErrorStream(), "pocket-search-errors");
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        token = Digests.hex(bytes);
        Arrays.fill(bytes, (byte) 0);
        try (OutputStream stdin = child.getOutputStream()) {
            stdin.write(
                    (new JSONObject().put("token", token).toString() + "\n")
                            .getBytes(StandardCharsets.UTF_8));
        }
        port = awaitPort(ready);
    }

    private static String readReady(InputStream input) throws IOException {
        try (BufferedInputStream in = new BufferedInputStream(input)) {
            StringBuilder line = new StringBuilder();
            while (line.length() < 4096) {
                int c = in.read();
                if (c == '\n') return line.toString();
                if (c < 0 || c > 127) break;
                line.append((char) c);
            }
            throw new IOException(START_ERROR);
        }
    }

    private int awaitPort(FutureTask<String> ready) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
        while (System.nanoTime() < deadline) {
            check();
            try {
                JSONObject state = new JSONObject(ready.get(100, TimeUnit.MILLISECONDS));
                check();
                int value = state.optInt("port");
                if (!state.optBoolean("ready")
                        || value < 1024
                        || value > 65535
                        || !process.isAlive()) throw new IOException(START_ERROR);
                return value;
            } catch (TimeoutException loading) {
                /* Check the gate again. */
            } catch (JSONException | ExecutionException failed) {
                throw new IOException(START_ERROR, failed);
            }
        }
        throw new IOException(START_ERROR);
    }

    private File prepare() throws Exception {
        File base = new File(context.getNoBackupFilesDir(), "search-runtime-v1");
        RuntimeFiles.directory(base);
        synchronized (INSTALL_LOCK) {
            try (RandomAccessFile lock =
                            new RandomAccessFile(new File(base, "runtime.lock"), "rw");
                    java.nio.channels.FileLock held = lock.getChannel().lock()) {
                check();
                String stamp;
                try (InputStream in = context.getAssets().open("search/runtime-id.txt")) {
                    stamp = RuntimeFiles.stamp(in);
                }
                File marker = new File(base, "ready.txt"), packages = new File(base, "packages");
                String required = "searx/__init__.py";
                if (!RuntimeFiles.ready(marker, stamp) || !new File(packages, required).isFile()) {
                    Files.deleteIfExists(marker.toPath());
                    try (InputStream in = context.getAssets().open("search/python.zip")) {
                        RuntimeFiles.unpack(
                                in, packages, required, 128L * 1024 * 1024, stamp, this::check);
                    }
                    RuntimeFiles.refresh(marker, stamp.getBytes(StandardCharsets.US_ASCII));
                }
                try (InputStream in = context.getAssets().open("search/server.py")) {
                    RuntimeFiles.refresh(
                            new File(base, "server.py"), RuntimeFiles.read(in, 128 * 1024));
                }
            }
        }
        return base;
    }

    /** Called from the UI, consent watcher, or cancellation path. */
    public void cancel() {
        if (!cancelled.compareAndSet(false, true)) return;
        guardian.shutdownNow();
        NativeProcess.requestStop(process);
        LoopbackHttp.cancel(connection);
    }

    /** Worker cleanup also covers cancellation racing with ProcessBuilder.start(). */
    @Override
    public void close() {
        cancel();
        NativeProcess.terminate(process, 1);
        token = null;
    }
}
