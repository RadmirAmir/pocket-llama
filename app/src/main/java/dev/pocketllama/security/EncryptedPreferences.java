package dev.pocketllama.security;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Iterator;
import java.util.function.Supplier;

/** Atomic authenticated settings. Every reader sees one complete revision. */
public final class EncryptedPreferences {
    private static final String FILE = "server.bin";
    private static final int MAX_BYTES = 65536;
    private final Context context;
    private volatile Snapshot cached;

    /**
     * Construction is safe on the UI thread. Access to storage is deferred to the caller's worker.
     */
    public EncryptedPreferences(Context context) {
        this.context = context.getApplicationContext();
    }

    public static final class Snapshot {
        private final JSONObject data;

        private Snapshot(JSONObject data) {
            this.data = data;
        }

        public String getString(String key, String fallback) {
            return data.has(key) ? data.optString(key, fallback) : fallback;
        }

        public int getInt(String key, int fallback) {
            return data.optInt(key, fallback);
        }

        public boolean getBoolean(String key, boolean fallback) {
            return data.optBoolean(key, fallback);
        }
    }

    private JSONObject read() throws Exception {
        if (!new File(Vault.root(context), FILE).exists()) return new JSONObject();
        byte[] bytes = Vault.read(context, FILE, MAX_BYTES);
        try {
            return new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    public Snapshot reload() {
        try {
            Snapshot snapshot = new Snapshot(read());
            cached = snapshot;
            return snapshot;
        } catch (Exception e) {
            throw new IllegalStateException("Не удалось прочитать защищённые настройки", e);
        }
    }

    public String getString(String key, String fallback) {
        Snapshot previous = cached;
        return (previous == null ? reload() : previous).getString(key, fallback);
    }

    /** Never let optional fingerprint entries make the settings too large to read back. */
    private void write(JSONObject data) throws Exception {
        byte[] bytes = data.toString().getBytes(StandardCharsets.UTF_8);
        try {
            if (bytes.length > MAX_BYTES) {
                Arrays.fill(bytes, (byte) 0);
                Iterator<String> fields = data.keys();
                while (fields.hasNext())
                    if (fields.next().startsWith("modelHash:")) fields.remove();
                bytes = data.toString().getBytes(StandardCharsets.UTF_8);
                if (bytes.length > MAX_BYTES) throw new IOException("Слишком большой файл");
            }
            Vault.write(context, FILE, bytes);
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    private interface Change {
        boolean apply(JSONObject next) throws JSONException;
    }

    /** JVM mutex for overlapping locks within one process, file lock across Android processes. */
    private Snapshot update(Change change) {
        synchronized (EncryptedPreferences.class) {
            try (RandomAccessFile file =
                            new RandomAccessFile(
                                    new File(Vault.root(context), "server.lock"), "rw");
                    FileLock ignored = file.getChannel().lock()) {
                JSONObject next = read();
                if (change.apply(next)) write(next);
                Snapshot result = new Snapshot(next);
                cached = result;
                return result;
            } catch (Exception e) {
                throw new IllegalStateException("Не удалось сохранить защищённые настройки", e);
            }
        }
    }

    public String getOrCreate(String key, Supplier<String> create) {
        String existing = getString(key, null);
        if (existing != null) return existing;
        return update(
                        next -> {
                            if (next.has(key)) return false;
                            next.put(key, create.get());
                            return true;
                        })
                .getString(key, null);
    }

    public Editor edit() {
        return new Editor();
    }

    public final class Editor {
        private final JSONObject values = new JSONObject();

        private Editor put(String key, Object value) {
            try {
                values.put(key, value);
                return this;
            } catch (JSONException e) {
                throw new IllegalArgumentException(e);
            }
        }

        public Editor putString(String key, String value) {
            return put(key, value);
        }

        public Editor putInt(String key, int value) {
            return put(key, value);
        }

        public Editor putBoolean(String key, boolean value) {
            return put(key, value);
        }

        public void apply() {
            update(
                    next -> {
                        Iterator<String> keys = values.keys();
                        while (keys.hasNext()) {
                            String key = keys.next();
                            next.put(key, values.get(key));
                        }
                        return true;
                    });
        }
    }
}
