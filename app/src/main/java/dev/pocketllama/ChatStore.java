package dev.pocketllama;

import android.content.Context;

import dev.pocketllama.security.Vault;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** The process owns the writer, so a successful handoff survives Activity recreation. */
final class ChatStore {
    private static final String FILE = "chat.bin";
    static final int MAX_BYTES = 12 * 1024 * 1024;
    private static final HistoryQueue QUEUE =
            new HistoryQueue(Executors.newSingleThreadExecutor(r -> new Thread(r, "chat-history")));

    private ChatStore() {}

    static void read(Runnable reader) {
        QUEUE.read(reader);
    }

    static JSONObject history(Context context) {
        File file = new File(Vault.root(context), FILE);
        if (!file.exists()) return UiMessage.object("messages", new JSONArray());
        try {
            byte[] bytes = Vault.read(context, FILE, MAX_BYTES);
            try {
                return parse(new String(bytes, StandardCharsets.UTF_8));
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Не удалось открыть защищённую историю. Данные сохранены", e);
        }
    }

    private static JSONObject parse(String value) throws Exception {
        JSONObject history = new JSONObject(value);
        JSONArray messages = history.optJSONArray("messages");
        if (messages == null || messages.length() > 64)
            throw new IOException("Некорректная история");
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.optJSONObject(i);
            if (message == null
                    || !("user".equals(message.optString("role"))
                            || "assistant".equals(message.optString("role"))))
                throw new IOException("Некорректная история");
        }
        return history;
    }

    static void save(Context context, String value, Consumer<Exception> error) {
        if (value == null || value.length() > MAX_BYTES) {
            error.accept(new IOException("История слишком большая"));
            return;
        }
        QUEUE.save(
                () -> {
                    try {
                        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
                        try {
                            if (bytes.length > MAX_BYTES)
                                throw new IOException("История слишком большая");
                            parse(value);
                            Vault.write(context, FILE, bytes);
                        } finally {
                            Arrays.fill(bytes, (byte) 0);
                        }
                    } catch (Exception e) {
                        error.accept(e);
                    }
                });
    }
}
