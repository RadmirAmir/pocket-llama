package dev.pocketllama.photo;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.SystemClock;

import dev.pocketllama.ChatApi;
import dev.pocketllama.core.ServerCommand;
import dev.pocketllama.inference.PrivateModelServer;

import org.json.*;

import java.io.*;
import java.util.*;

/** Dedicated authenticated CPU VLM. Never changes the user's chat model or template settings. */
public final class SuryaRuntime implements AutoCloseable {
    public interface Check {
        void run() throws Exception;
    }

    public interface Output {
        void chunk(String text) throws Exception;
    }

    public interface Status {
        void update(String stage, String message) throws Exception;
    }

    private static final int MAX_JPEG_BYTES = 7 * 1024 * 1024;
    private final PrivateModelServer server;
    private final boolean ovis;
    private final Check check;
    private final long loadMs;
    private JSONObject lastMetrics = new JSONObject();
    private volatile ChatApi client;
    private volatile boolean cancelled;

    public SuryaRuntime(Context context, File model, Check check) throws Exception {
        this(context, model, check, null);
    }

    /** Ovis uses the same authenticated image transport with its own projector and prompt. */
    SuryaRuntime(Context context, File model, Check check, String ovisProjector) throws Exception {
        long started = SystemClock.elapsedRealtime();
        this.check = check;
        ovis = ovisProjector != null;
        server =
                new PrivateModelServer(
                        context,
                        ovis ? PrivateModelServer.Role.OVIS : PrivateModelServer.Role.PAGE,
                        check::run,
                        (binary, stdin, cfg, alias) -> {
                            cfg.modelName = model.getName();
                            cfg.projectorName = ovis ? ovisProjector : "surya-2-mmproj.gguf";
                            cfg.contextPerSlot = 16384;
                            List<String> command =
                                    ServerCommand.buildVision(binary, model, stdin, cfg, alias);
                            command.addAll(
                                    Arrays.asList(
                                            "--image-min-tokens",
                                            String.valueOf(
                                                    ovis ? 1024 : SuryaImageSize.MIN_IMAGE_TOKENS),
                                            "--image-max-tokens",
                                            String.valueOf(
                                                    ovis
                                                            ? 2048
                                                            : SuryaImageSize.MAX_IMAGE_TOKENS)));
                            return command;
                        });
        loadMs = SystemClock.elapsedRealtime() - started;
    }

    public String request(
            Bitmap input, String prompt, boolean structured, boolean table, int tokens)
            throws Exception {
        return request(
                input,
                prompt,
                structured,
                table,
                tokens,
                table
                        ? SuryaImageSize.Task.TABLE
                        : structured ? SuryaImageSize.Task.LAYOUT : SuryaImageSize.Task.BLOCK,
                null);
    }

    public long loadMs() {
        return loadMs;
    }

    public JSONObject metrics() {
        return lastMetrics;
    }

    public String request(
            Bitmap input,
            String prompt,
            boolean structured,
            boolean table,
            int tokens,
            SuryaImageSize.Task task,
            Output output)
            throws Exception {
        return request(input, prompt, structured, table, tokens, task, output, null);
    }

    public String request(
            Bitmap input,
            String prompt,
            boolean structured,
            boolean table,
            int tokens,
            SuryaImageSize.Task task,
            Output output,
            Status status)
            throws Exception {
        lastMetrics = new JSONObject();
        long started = SystemClock.elapsedRealtime();
        ensureActive();
        if (status != null) status.update("prepare", "Подготавливаем изображение");
        int[] size = SuryaImageSize.fit(input.getWidth(), input.getHeight(), task);
        byte[] encoded = encode(input, size);
        try {
            long prepareMs = SystemClock.elapsedRealtime() - started;
            JSONObject body = options(structured, table, tokens);
            Generation generation = new Generation(task, structured, output, status);
            return generation.run(body, prompt, encoded, size, prepareMs);
        } finally {
            Arrays.fill(encoded, (byte) 0);
        }
    }

    private void ensureActive() throws Exception {
        check.run();
        if (cancelled || !server.isAlive())
            throw new IOException(
                    ovis ? "OvisOCR3 остановлена" : "Surya остановлена. Готовые области сохранены");
    }

    private static byte[] encode(Bitmap input, int[] size) throws IOException {
        Bitmap scaled =
                size[0] == input.getWidth() && size[1] == input.getHeight()
                        ? input
                        : Bitmap.createScaledBitmap(input, size[0], size[1], true);
        try {
            byte[] jpeg = ScanImages.jpeg(scaled, 95);
            if (jpeg.length <= MAX_JPEG_BYTES) return jpeg;
            Arrays.fill(jpeg, (byte) 0);
            jpeg = ScanImages.jpeg(scaled, 85);
            if (jpeg.length <= MAX_JPEG_BYTES) return jpeg;
            Arrays.fill(jpeg, (byte) 0);
            throw new IOException("Слишком сложное изображение. Разделите страницу");
        } finally {
            if (scaled != input) scaled.recycle();
        }
    }

    private JSONObject options(boolean structured, boolean table, int tokens) throws JSONException {
        JSONObject body =
                new JSONObject()
                        .put("model", server.alias())
                        .put("stream", true)
                        .put("max_tokens", tokens)
                        .put("temperature", 0.0)
                        .put("top_p", 0.1)
                        .put("min_p", 0)
                        .put("repeat_penalty", 1.0)
                        .put("reasoning_budget_tokens", 0)
                        .put("reasoning_effort", "none")
                        .put("chat_template_kwargs", new JSONObject().put("enable_thinking", false))
                        .put("cache_prompt", false)
                        .put("return_progress", true)
                        .put("stream_options", new JSONObject().put("include_usage", true));
        if (structured)
            body.put(
                    "response_format",
                    new JSONObject()
                            .put("type", "json_schema")
                            .put(
                                    "json_schema",
                                    new JSONObject()
                                            .put("name", table ? "table" : "layout")
                                            .put("strict", true)
                                            .put("schema", SuryaProtocol.schema(table))));
        return body;
    }

    /**
     * All mutable stream state belongs to this request. A callback error always wins over cancel.
     */
    private final class Generation implements ChatApi.Listener {
        private final SuryaImageSize.Task task;
        private final Output output;
        private final Status status;
        private final SuryaOutputGuard guard;
        private final StringBuilder text = new StringBuilder();
        private final ChatApi api = server.client(180000);
        private String finish = "";
        private long progressAt;
        private Exception failure;

        Generation(SuryaImageSize.Task task, boolean structured, Output output, Status status) {
            this.task = task;
            this.output = output;
            this.status = status;
            guard = structured ? null : new SuryaOutputGuard(task == SuryaImageSize.Task.PAGE);
        }

        String run(JSONObject options, String prompt, byte[] jpeg, int[] size, long prepareMs)
                throws Exception {
            long limit = SuryaDeadline.milliseconds(task);
            SuryaDeadline deadline = new SuryaDeadline(limit, api::cancel);
            Exception transport = null;
            client = api;
            try {
                ensureActive();
                report("input", SuryaInputProgress.message(null));
                api.streamImage(options, prompt, jpeg, this);
            } catch (Exception e) {
                transport = e;
            } finally {
                deadline.close();
                client = null;
                if (failure == null)
                    failure = deadline.expired() ? new Incomplete("deadline") : transport;
                String reason =
                        failure instanceof Incomplete ? ((Incomplete) failure).reason : finish;
                lastMetrics =
                        api.statistics()
                                .put("task", task.name().toLowerCase(Locale.ROOT))
                                .put("prepare_ms", prepareMs)
                                .put("image_width", size[0])
                                .put("image_height", size[1])
                                .put("max_tokens", options.getInt("max_tokens"))
                                .put("deadline_ms", limit)
                                .put("finish", reason);
            }
            if (failure != null) throw failure;
            ensureActive();
            if (!finish.equals("stop")) throw new Incomplete(finish);
            if (text.length() == 0)
                throw new IOException(
                        ovis
                                ? "OvisOCR3 вернула пустой ответ"
                                : "Surya вернула пустой ответ. Повторите область");
            return text.toString();
        }

        private void fail(Exception e) {
            failure = e;
            api.cancel();
        }

        private void report(String phase, String message) throws Exception {
            if (status != null) status.update(phase, message);
        }

        @Override
        public void chunk(String s, String reasoning) {
            try {
                check.run();
                if (text.length() + s.length() > 600000) throw new Incomplete("output_limit");
                if (text.length() == 0 && !s.isEmpty()) report("text", "Распознаём текст");
                text.append(s);
                if (output != null) output.chunk(s);
                if (guard != null) guard.append(s);
            } catch (SuryaOutputGuard.Repetition e) {
                fail(new Incomplete("repetition"));
            } catch (Exception e) {
                fail(e);
            }
        }

        @Override
        public void progress(JSONObject p, JSONObject metrics) {
            try {
                check.run();
                if (text.length() > 0 || p == null) return;
                long now = SystemClock.elapsedRealtime();
                long total = p.optLong("total", 0);
                if (now - progressAt >= 1000 || total > 0 && p.optLong("processed", -1) == total) {
                    progressAt = now;
                    report("input", SuryaInputProgress.message(p));
                }
            } catch (Exception e) {
                fail(e);
            }
        }

        @Override
        public void complete(String why, JSONObject usage) {
            finish = why;
        }
    }

    public static final class Incomplete extends IOException {
        public final String reason;

        Incomplete(String why) {
            super(
                    why.equals("repetition")
                            ? "Surya повторяет фрагмент; повтор остановлен. Можно продолжить"
                                    + " оставшиеся области"
                            : why.equals("deadline")
                                    ? "Истекло время запроса Surya. Готовые области сохранены;"
                                            + " можно продолжить"
                                    : "Surya не завершила область ("
                                            + why
                                            + "). Можно продолжить распознавание");
            reason = why;
        }
    }

    public void cancel() {
        cancelled = true;
        ChatApi active = client;
        if (active != null) active.cancel();
        server.cancel();
    }

    @Override
    public void close() {
        cancelled = true;
        ChatApi active = client;
        if (active != null) active.cancel();
        server.close();
    }
}
