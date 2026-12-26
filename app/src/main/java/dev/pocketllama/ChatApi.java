package dev.pocketllama;

import dev.pocketllama.core.GenerationProfile;
import dev.pocketllama.core.HttpConnections;
import dev.pocketllama.core.LoopbackHttp;
import dev.pocketllama.core.SseReader;
import dev.pocketllama.core.TextAttachment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/** Authenticated, loopback-only OpenAI chat client. API key never enters the WebView. */
public final class ChatApi {
    private final int port;
    private final String apiKey;
    private volatile HttpURLConnection active;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final int streamIdleTimeoutMs;
    private long startedAt, firstOutputAt, firstTextAt;
    private JSONObject timings = new JSONObject();

    public interface Listener {
        void chunk(String content, String reasoning);

        void complete(String finishReason, JSONObject usage);

        default void progress(JSONObject prompt, JSONObject metrics) {}
    }

    public ChatApi(int port, String apiKey) {
        this(port, apiKey, 120000);
    }

    public ChatApi(int port, String apiKey, int streamIdleTimeoutMs) {
        if (port < 1024 || port > 65535) throw new IllegalArgumentException("Некорректный порт");
        if (streamIdleTimeoutMs < 1 || streamIdleTimeoutMs > 180000)
            throw new IllegalArgumentException("Некорректный тайм-аут");
        this.port = port;
        this.apiKey = apiKey;
        this.streamIdleTimeoutMs = streamIdleTimeoutMs;
    }

    public JSONObject capabilities() throws Exception {
        HttpURLConnection connection = open("/props", 3000);
        active = connection;
        try {
            if (cancelled.get()) throw new IOException("Ответ остановлен");
            if (connection.getResponseCode() != 200)
                throw new LoopbackHttp.HttpFailure(connection.getResponseCode(), error(connection));
            JSONObject props = new JSONObject(read(connection.getInputStream(), 2 * 1024 * 1024));
            JSONObject modalities = props.optJSONObject("modalities");
            JSONObject defaults = props.optJSONObject("default_generation_settings");
            return new JSONObject()
                    .put("ready", true)
                    .put("vision", modalities != null && modalities.optBoolean("vision", false))
                    .put("context", defaults == null ? 0 : defaults.optInt("n_ctx", 0))
                    .put("alias", props.optString("model_alias", "mobile-llama"));
        } finally {
            if (active == connection) active = null;
            connection.disconnect();
        }
    }

    public static JSONObject request(
            JSONArray messages, boolean thinking, int maxTokens, boolean vision) throws Exception {
        return request(messages, thinking, maxTokens, vision, GenerationProfile.STANDARD);
    }

    public static JSONObject request(
            JSONArray messages,
            boolean thinking,
            int maxTokens,
            boolean vision,
            GenerationProfile profile)
            throws Exception {
        if (messages.length() == 0 || messages.length() > 64)
            throw new IOException("Слишком длинная история. Начните новый диалог.");
        boolean hasUser = false;
        int imageCount = 0;
        long totalChars = 0;
        JSONArray validated = new JSONArray();
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.getJSONObject(i);
            String role = message.getString("role");
            if (!role.equals("user") && !role.equals("assistant") && !role.equals("system"))
                throw new IOException("Некорректная роль сообщения");
            hasUser |= role.equals("user");
            Object content = message.get("content");
            if (content instanceof String) totalChars += ((String) content).length();
            else if (content instanceof JSONArray) {
                JSONArray parts = (JSONArray) content;
                if (!role.equals("user") || parts.length() > 9)
                    throw new IOException("Некорректное вложение");
                for (int j = 0; j < parts.length(); j++) {
                    JSONObject part = parts.getJSONObject(j);
                    String type = part.getString("type");
                    if (type.equals("text")) totalChars += part.getString("text").length();
                    else if (type.equals("image_url")) {
                        if (!vision)
                            throw new IOException(
                                    "Запущенная модель не принимает изображения. Выберите"
                                            + " совместимый mmproj и перезапустите API.");
                        String url = part.getJSONObject("image_url").getString("url");
                        if (!url.startsWith("data:image/jpeg;base64,")
                                && !url.startsWith("data:image/png;base64,"))
                            throw new IOException("Изображение должно быть локальным JPEG или PNG");
                        if (url.length() > 3 * 1024 * 1024)
                            throw new IOException("Изображение слишком большое");
                        totalChars += url.length();
                        imageCount++;
                    } else throw new IOException("Неподдерживаемый тип вложения");
                }
            } else throw new IOException("Некорректное содержимое сообщения");
            validated.put(new JSONObject().put("role", role).put("content", content));
        }
        if (!hasUser || imageCount > 24 || totalChars > 10 * 1024 * 1024)
            throw new IOException("Слишком большой диалог. Начните новый.");
        int limit = Math.max(64, Math.min(2048, maxTokens));
        JSONObject body =
                new JSONObject()
                        .put("model", "mobile-llama")
                        .put("messages", validated)
                        .put("stream", true)
                        .put("max_tokens", limit)
                        .put(
                                "temperature",
                                profile == GenerationProfile.STANDARD && thinking
                                        ? 0.6
                                        : profile.temperature)
                        .put("top_p", profile.topP)
                        .put("top_k", profile.topK)
                        .put("min_p", 0.0)
                        .put("repeat_penalty", profile == GenerationProfile.LFM3 ? 1.1 : 1.0)
                        .put(
                                "chat_template_kwargs",
                                new JSONObject().put("enable_thinking", thinking))
                        .put("cache_prompt", true)
                        .put("return_progress", true)
                        .put("timings_per_token", true)
                        .put("stream_options", new JSONObject().put("include_usage", true));
        // Keep room for a final answer. The native sampler closes the model's own thinking tag.
        body.put("reasoning_budget_tokens", thinking ? Math.min(256, limit / 2) : 0);
        if (!thinking) body.put("reasoning_effort", "none");
        return body;
    }

    /** Count the actual selected model's templated text, rather than guessing from characters. */
    public int tokens(JSONObject body) throws Exception {
        JSONObject formatted = json("/apply-template", body);
        Object prompt = formatted.get("prompt");
        if (!(prompt instanceof String))
            throw new IOException(
                    "Для поиска по базе знаний отправьте текстовое сообщение без фотографий");
        return json(
                        "/tokenize",
                        new JSONObject()
                                .put("content", prompt)
                                .put("add_special", true)
                                .put("parse_special", true))
                .getJSONArray("tokens")
                .length();
    }

    private JSONObject json(String path, JSONObject body) throws Exception {
        HttpURLConnection c = open(path, 15000);
        active = c;
        try {
            if (cancelled.get()) throw new IOException("Ответ остановлен");
            post(c, Body.json(body), false);
            return new JSONObject(read(c.getInputStream(), 12 * 1024 * 1024));
        } finally {
            if (active == c) active = null;
            c.disconnect();
        }
    }

    // Only the small JSON envelope is serialized for scanner images. The raw JPEG
    // goes through the standard encoder directly into the fixed-length HTTP body.
    static final class Body {
        private final byte[] prefix, jpeg, suffix;
        private final int length;

        private Body(byte[] prefix, byte[] jpeg, byte[] suffix) throws IOException {
            this.prefix = prefix;
            this.jpeg = jpeg;
            this.suffix = suffix;
            long size = prefix.length;
            if (jpeg != null) size += 4L * ((jpeg.length + 2L) / 3) + suffix.length;
            if (size > 12L * 1024 * 1024) throw new IOException("Слишком большой запрос");
            length = (int) size;
        }

        static Body json(JSONObject value) throws IOException {
            return new Body(value.toString().getBytes(StandardCharsets.UTF_8), null, null);
        }

        static Body image(JSONObject options, String prompt, byte[] jpeg) throws Exception {
            if (jpeg == null
                    || jpeg.length == 0
                    || jpeg.length > 7 * 1024 * 1024
                    || options.has("messages")) throw new IOException("Некорректное вложение");
            // Serialize through the same JSONObject implementation as chat. The
            // placeholder never contains user data and is removed before writing.
            String marker = java.util.UUID.randomUUID().toString();
            JSONObject image = new JSONObject().put("url", "data:image/jpeg;base64," + marker);
            JSONArray content =
                    new JSONArray()
                            .put(new JSONObject().put("type", "image_url").put("image_url", image))
                            .put(new JSONObject().put("type", "text").put("text", prompt));
            JSONObject message = new JSONObject().put("role", "user").put("content", content);
            JSONObject request = new JSONObject();
            java.util.Iterator<String> keys = options.keys();
            while (keys.hasNext()) {
                String name = keys.next();
                request.put(name, options.get(name));
            }
            request.put("messages", new JSONArray().put(message));
            String envelope = request.toString();
            int index = envelope.indexOf(marker);
            if (index < 0 || index != envelope.lastIndexOf(marker))
                throw new IOException("Некорректное вложение");
            return new Body(
                    envelope.substring(0, index).getBytes(StandardCharsets.UTF_8),
                    jpeg,
                    envelope.substring(index + marker.length()).getBytes(StandardCharsets.UTF_8));
        }

        void write(OutputStream out) throws IOException {
            out.write(prefix);
            if (jpeg == null) return;
            // Closing the encoder must emit the final padding but keep HTTP open for the suffix.
            OutputStream sink =
                    new OutputStream() {
                        @Override
                        public void write(int value) throws IOException {
                            out.write(value);
                        }

                        @Override
                        public void write(byte[] bytes, int start, int count) throws IOException {
                            if (Thread.currentThread().isInterrupted())
                                throw new java.io.InterruptedIOException();
                            out.write(bytes, start, count);
                        }
                    };
            try (OutputStream encoded = java.util.Base64.getEncoder().wrap(sink)) {
                encoded.write(jpeg);
            }
            out.write(suffix);
        }
    }

    public void streamImage(JSONObject options, String prompt, byte[] jpeg, Listener listener)
            throws Exception {
        if (cancelled.get()) {
            listener.complete("cancelled", new JSONObject());
            return;
        }
        stream(Body.image(options, prompt, jpeg), listener);
    }

    public void stream(JSONObject body, Listener listener) throws Exception {
        if (cancelled.get()) {
            listener.complete("cancelled", new JSONObject());
            return;
        }
        stream(Body.json(body), listener);
    }

    private void stream(Body body, Listener listener) throws Exception {
        startedAt = System.nanoTime();
        firstOutputAt = firstTextAt = 0;
        timings = new JSONObject();
        HttpURLConnection connection = open("/v1/chat/completions", streamIdleTimeoutMs);
        active = connection;
        Response response = new Response(listener);
        try {
            if (cancelled.get()) throw new IOException("Ответ остановлен");
            post(connection, body, true);
            try (InputStream input = connection.getInputStream();
                    InputStreamReader text = new InputStreamReader(input, StandardCharsets.UTF_8)) {
                SseReader events = new SseReader(text, true);
                String event;
                while (!cancelled.get() && (event = events.next()) != null) {
                    if (event.equals("[DONE]")) {
                        if (response.finish.isEmpty()) response.finish = "stop";
                        break;
                    }
                    response.receive(new JSONObject(event));
                }
            }
            if (response.finish.isEmpty() && !cancelled.get())
                throw new EOFException("Соединение закрылось до завершения ответа");
        } catch (Exception error) {
            // A valid finish followed by the local server dropping the connection
            // still completes the request. Missing finish leaves retries to the caller.
            boolean complete = !response.finish.isEmpty() && LoopbackHttp.disconnected(error);
            if (!cancelled.get() && !complete) {
                if (error instanceof SocketTimeoutException)
                    throw new IOException(
                            "Сервер долго не присылает обновления. Попробуйте новый диалог,"
                                + " контекст 2048 и ответ 256 токенов. Проверьте логи и состояние"
                                + " API.",
                            error);
                throw error;
            }
        } finally {
            if (active == connection) active = null;
            connection.disconnect();
        }
        // A terminal callback is delivered once, even if the listener itself fails.
        listener.complete(cancelled.get() ? "cancelled" : response.finish, response.usage);
    }

    private final class Response {
        final Listener listener;
        JSONObject usage = new JSONObject();
        String finish = "";

        Response(Listener listener) {
            this.listener = listener;
        }

        void receive(JSONObject chunk) throws Exception {
            if (chunk.has("error")) throw new LoopbackHttp.Failure(message(chunk));
            JSONObject receivedUsage = chunk.optJSONObject("usage");
            if (receivedUsage != null) usage = receivedUsage;
            JSONObject receivedTimings = chunk.optJSONObject("timings");
            if (receivedTimings != null) timings = receivedTimings;
            JSONObject prompt = chunk.optJSONObject("prompt_progress");
            if (prompt != null || receivedTimings != null) listener.progress(prompt, statistics());
            JSONArray choices = chunk.optJSONArray("choices");
            if (choices == null || choices.length() == 0 || cancelled.get()) return;
            JSONObject choice = choices.getJSONObject(0), delta = choice.optJSONObject("delta");
            if (delta != null) {
                String content = nullableString(delta, "content"),
                        reasoning = nullableString(delta, "reasoning_content");
                if (!content.isEmpty() || !reasoning.isEmpty()) {
                    if (firstOutputAt == 0) firstOutputAt = System.nanoTime();
                    if (!content.isEmpty() && firstTextAt == 0) firstTextAt = System.nanoTime();
                    listener.chunk(content, reasoning);
                }
            }
            if (!choice.isNull("finish_reason")) finish = choice.optString("finish_reason", "");
        }
    }

    private void post(HttpURLConnection c, Body body, boolean stream) throws Exception {
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        if (stream) c.setRequestProperty("Accept", "text/event-stream");
        c.setFixedLengthStreamingMode(body.length);
        if (cancelled.get()) throw new IOException("Ответ остановлен");
        try (OutputStream output = c.getOutputStream()) {
            body.write(output);
        }
        if (c.getResponseCode() != 200)
            throw new LoopbackHttp.HttpFailure(c.getResponseCode(), error(c));
    }

    public void cancel() {
        if (cancelled.compareAndSet(false, true)) HttpConnections.disconnectAsync(active);
    }

    public boolean isCancelled() {
        return cancelled.get();
    }

    public JSONObject statistics() {
        JSONObject result = new JSONObject();
        try {
            if (startedAt > 0)
                result.put("request_ms", (System.nanoTime() - startedAt) / 1_000_000.0);
            if (firstOutputAt > 0)
                result.put("first_output_ms", (firstOutputAt - startedAt) / 1_000_000.0);
            if (firstTextAt > 0)
                result.put("first_text_ms", (firstTextAt - startedAt) / 1_000_000.0);
            for (String key :
                    new String[] {
                        "prompt_n",
                        "prompt_ms",
                        "prompt_per_second",
                        "predicted_n",
                        "predicted_ms",
                        "predicted_per_second",
                        "cache_n"
                    }) {
                double value = timings.optDouble(key, Double.NaN);
                if (Double.isFinite(value) && value >= 0) result.put(key, value);
            }
        } catch (Exception impossible) {
            throw new IllegalStateException(impossible);
        }
        return result;
    }

    private HttpURLConnection open(String path, int timeout) throws IOException {
        return LoopbackHttp.open(port, path, apiKey, 4000, timeout);
    }

    private static String nullableString(JSONObject value, String key) {
        return value.isNull(key) ? "" : value.optString(key, "");
    }

    private static String read(InputStream input, int limit) throws IOException {
        try (InputStream source = input) {
            return new String(TextAttachment.readLimited(source, limit), StandardCharsets.UTF_8);
        }
    }

    private static String error(HttpURLConnection connection) {
        try {
            InputStream input = connection.getErrorStream();
            String text = input == null ? "" : read(input, 256 * 1024);
            String result = message(new JSONObject(text));
            String lower = result.toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("context")
                    && (lower.contains("exceed") || lower.contains("too large")))
                return "Текст, изображения и история не помещаются в контекст модели. Начните новый"
                        + " диалог или увеличьте контекст в настройках.\n"
                        + result;
            return "API " + connection.getResponseCode() + ": " + result;
        } catch (Exception ignored) {
            return "Ошибка API. Проверьте состояние сервера и его логи.";
        }
    }

    private static String message(JSONObject object) {
        JSONObject error = object.optJSONObject("error");
        return error != null
                ? error.optString("message", "Ошибка модели")
                : object.optString("message", object.optString("error", "Ошибка модели"));
    }
}
