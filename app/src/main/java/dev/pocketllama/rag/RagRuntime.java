package dev.pocketllama.rag;

import android.content.Context;

import dev.pocketllama.core.HttpConnections;
import dev.pocketllama.core.LoopbackHttp;
import dev.pocketllama.inference.PrivateModelServer;

import org.json.*;

import java.io.*;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Short-lived CPU embedding process. The coordinator releases the chat model first. */
public final class RagRuntime implements AutoCloseable {
    private final RagText.Check check;
    private final PrivateModelServer server;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private volatile HttpURLConnection active;

    public RagRuntime(Context c, File model, RagText.Check check) throws Exception {
        this.check = check;
        server =
                new PrivateModelServer(
                        c,
                        PrivateModelServer.Role.SEARCH,
                        this::check,
                        (binary, stdin, config, alias) ->
                                Arrays.asList(
                                        binary.getAbsolutePath(),
                                        "--model",
                                        model.getAbsolutePath(),
                                        "--alias",
                                        alias,
                                        "--host",
                                        "127.0.0.1",
                                        "--port",
                                        Integer.toString(config.port),
                                        "--api-key-file",
                                        stdin.getAbsolutePath(),
                                        "--embeddings",
                                        "--pooling",
                                        "mean",
                                        "--embd-normalize",
                                        "2",
                                        "--ctx-size",
                                        "2048",
                                        "--parallel",
                                        "1",
                                        "--batch-size",
                                        "2048",
                                        "--ubatch-size",
                                        "2048",
                                        "--threads",
                                        ""
                                                + Math.max(
                                                        1,
                                                        Math.min(
                                                                4,
                                                                Runtime.getRuntime()
                                                                        .availableProcessors())),
                                        "--threads-batch",
                                        "4",
                                        "--device",
                                        "none",
                                        "--load-mode",
                                        "mmap",
                                        "--cache-ram",
                                        "0",
                                        "--no-webui",
                                        "--no-slots",
                                        "--offline",
                                        "--fit",
                                        "off",
                                        "--log-colors",
                                        "off",
                                        "--log-verbosity",
                                        "0"));
    }

    private void check() throws Exception {
        if (cancelled.get()) throw new InterruptedException("Поиск остановлен");
        check.run();
    }

    public float[] embed(String prompt) throws Exception {
        check();
        JSONObject tokens =
                post(
                        "/tokenize",
                        new JSONObject()
                                .put("content", prompt)
                                .put("add_special", true)
                                .put("parse_special", false));
        JSONArray input = tokens.getJSONArray("tokens");
        if (input.length() > 2048)
            throw new IOException("Фрагмент превышает контекст EmbeddingGemma");
        // Only send token IDs. Literal special-token strings inside sources stay plain text.
        if (input.length() == 0) throw invalidResponse();
        for (int i = 0; i < input.length(); i++) {
            Object token = input.get(i);
            if (!(token instanceof Integer) || ((int) token) < 0) throw invalidResponse();
        }
        JSONObject result =
                post(
                        "/v1/embeddings",
                        new JSONObject()
                                .put("model", server.alias())
                                .put("input", input)
                                .put("encoding_format", "float"));
        JSONArray rows = result.getJSONArray("data");
        if (rows.length() != 1) throw invalidResponse();
        JSONArray values = rows.getJSONObject(0).getJSONArray("embedding");
        if (values.length() != RagText.DIMENSIONS) throw invalidResponse();
        float[] vector = new float[RagText.DIMENSIONS];
        for (int i = 0; i < vector.length; i++) vector[i] = (float) values.getDouble(i);
        check();
        return RagText.normalize(vector);
    }

    private static IOException invalidResponse() {
        return new IOException("Неверный ответ модели поиска");
    }

    private JSONObject post(String path, JSONObject body) throws Exception {
        check();
        HttpURLConnection c = server.open(path, 90000);
        active = c;
        try {
            check();
            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream out = c.getOutputStream()) {
                out.write(bytes);
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
            if (c.getResponseCode() != 200)
                throw new IOException("EmbeddingGemma: HTTP " + c.getResponseCode());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) != -1) {
                    check();
                    if (out.size() + n > 1024 * 1024)
                        throw new IOException("Слишком большой ответ EmbeddingGemma");
                    out.write(b, 0, n);
                }
            }
            check();
            return new JSONObject(out.toString("UTF-8"));
        } catch (IOException e) {
            check();
            throw e;
        } finally {
            active = null;
            c.disconnect();
        }
    }

    public void cancel() {
        if (cancelled.compareAndSet(false, true)) {
            server.cancel();
            HttpConnections.disconnectAsync(active);
        }
    }

    @Override
    public void close() {
        cancelled.set(true);
        server.close();
    }
}
