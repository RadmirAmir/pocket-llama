package dev.pocketllama.inference;

import android.content.Context;
import android.os.SystemClock;

import dev.pocketllama.ChatApi;
import dev.pocketllama.core.LoopbackHttp;
import dev.pocketllama.core.ServerConfig;

import org.json.JSONObject;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Short-lived CPU server for a single local task. It owns the random credentials, loopback endpoint
 * and child lifetime. Only the authenticated child with our unique alias may receive input.
 */
public final class PrivateModelServer implements AutoCloseable {
    public enum Role {
        PAGE(
                "surya-",
                180000,
                250,
                "Surya не запустилась",
                "Surya долго загружается. Освободите память и повторите"),
        SEARCH(
                "pocket-embeddings-",
                90000,
                150,
                "Не удалось запустить EmbeddingGemma",
                "EmbeddingGemma долго загружается. Повторите поиск");
        final String prefix, failure, timeout;
        final int loadMs, pollMs;

        Role(String prefix, int loadMs, int pollMs, String failure, String timeout) {
            this.prefix = prefix;
            this.loadMs = loadMs;
            this.pollMs = pollMs;
            this.failure = failure;
            this.timeout = timeout;
        }
    }

    public interface Check {
        void run() throws Exception;
    }

    public interface Command {
        List<String> build(File binary, File stdin, ServerConfig config, String alias);
    }

    private final String key = UUID.randomUUID().toString() + UUID.randomUUID();
    private final String alias;
    private final int port;
    private final Process child;
    private final Thread output;
    private final AtomicBoolean stopped = new AtomicBoolean();

    public PrivateModelServer(Context context, Role role, Check check, Command factory)
            throws Exception {
        check.run();
        alias = role.prefix + UUID.randomUUID();
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            port = socket.getLocalPort();
        }
        ServerConfig config = new ServerConfig();
        config.port = port;
        File binary = new File(context.getApplicationInfo().nativeLibraryDir, "libllama_cpu.so");
        List<String> command = factory.build(binary, new File("/proc/self/fd/0"), config, alias);
        ProcessBuilder builder = NativeProcess.builder(context, command, config);
        output = new Thread(this::drain, "private-model-output");
        output.setDaemon(true);
        child = builder.start();
        try {
            output.start();
            sendKey();
            awaitReady(role, check);
        } catch (Exception | Error e) {
            close();
            throw e;
        }
    }

    private void sendKey() throws IOException {
        byte[] bytes = key.getBytes(StandardCharsets.US_ASCII);
        try (OutputStream out = child.getOutputStream()) {
            out.write(bytes);
            out.write('\n');
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    private void awaitReady(Role role, Check check) throws Exception {
        long end = SystemClock.elapsedRealtime() + role.loadMs;
        ChatApi probe = new ChatApi(port, key);
        while (true) {
            check.run();
            if (!child.isAlive()) throw new IOException(role.failure);
            if (ready(probe, role)) {
                check.run();
                if (!child.isAlive()) throw new IOException(role.failure);
                return;
            }
            if (SystemClock.elapsedRealtime() >= end) throw new IOException(role.timeout);
            Thread.sleep(role.pollMs);
        }
    }

    private boolean ready(ChatApi probe, Role role) {
        try {
            JSONObject caps = probe.capabilities();
            return alias.equals(caps.optString("alias"))
                    && (role != Role.PAGE || caps.optBoolean("vision"));
        } catch (Exception loading) {
            return false;
        }
    }

    // A log line may include private text, or grow without a newline. Never store or display it.
    private void drain() {
        byte[] bytes = new byte[8192];
        try (InputStream in = child.getInputStream()) {
            while (in.read(bytes) != -1) {}
        } catch (IOException ignored) {
            /* Child stopped. */
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    public String alias() {
        return alias;
    }

    public boolean isAlive() {
        return !stopped.get() && child.isAlive();
    }

    public ChatApi client(int timeoutMs) {
        return new ChatApi(port, key, timeoutMs);
    }

    public HttpURLConnection open(String path, int timeoutMs) throws IOException {
        if (!isAlive()) throw new IOException("Локальная модель остановлена");
        return LoopbackHttp.open(port, path, key, 3000, timeoutMs);
    }

    /** Interrupt a blocked response even on Android releases where disconnect waits for a read. */
    public void cancel() {
        if (stopped.compareAndSet(false, true)) NativeProcess.requestStop(child);
    }

    @Override
    public void close() {
        stopped.set(true);
        NativeProcess.terminate(child, 3);
        try {
            output.join(1500);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
