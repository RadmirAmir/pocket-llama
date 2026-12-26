package dev.pocketllama.photo;

import android.content.Context;

import org.json.JSONObject;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;

/** Settings operations for the two pinned scanner downloads. No page or document data is read. */
public final class OcrModels {
    private static final String[] PACKS = {PhotoStore.OPEN, PhotoStore.OVIS};
    private static final Map<String, Install> active = new HashMap<>();
    private static final Map<String, String> errors = new HashMap<>();

    private OcrModels() {}

    public static String source(String id) {
        return OcrModelPack.source(id);
    }

    private static File preference(Context context) {
        return new File(context.getNoBackupFilesDir(), "ocr-default");
    }

    private static String preferenceValue(Context context) {
        File file = preference(context);
        if (file.isFile() && file.length() <= 32) {
            try {
                return new String(Files.readAllBytes(file.toPath()), StandardCharsets.US_ASCII);
            } catch (IOException unavailable) {
                // Retain access to the bundled scanner even after an interrupted update.
            }
        }
        return PhotoStore.BILINGUAL;
    }

    static String selected(Context context) {
        String id = preferenceValue(context);
        if (PhotoStore.isPaddle(id)) return id;
        if ((PhotoStore.OPEN.equals(id) || PhotoStore.OVIS.equals(id))
                && new OcrModelPack(context.getFilesDir(), id).ready()) return id;
        return PhotoStore.BILINGUAL;
    }

    private static synchronized void save(Context context, String id) throws IOException {
        File file = preference(context);
        File part = new File(file.getPath() + ".part");
        try {
            Files.write(part.toPath(), id.getBytes(StandardCharsets.US_ASCII));
            Files.move(part.toPath(), file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(part.toPath());
        }
    }

    /** Call from a worker thread. Selection verifies every byte without network access. */
    public static void select(Context context, String id) throws Exception {
        if (PhotoStore.isPaddle(id)) {
            save(context, id);
            return;
        }
        OcrModelPack pack = new OcrModelPack(context.getFilesDir(), id);
        try (Closeable held = pack.acquire()) {
            pack.prepare(false, () -> {}, (done, total, stage) -> {});
            save(context, id);
        }
    }

    public static synchronized void remove(Context context, String id) throws IOException {
        OcrModelPack pack = new OcrModelPack(context.getFilesDir(), id);
        requireIdle(context, id);
        try (Closeable held = pack.acquire()) {
            if (id.equals(preferenceValue(context))) save(context, PhotoStore.BILINGUAL);
            pack.remove();
            errors.remove(id);
        }
    }

    private static void requireIdle(Context context, String id) throws IOException {
        if (active.containsKey(id)) throw new IOException("Сначала завершите загрузку модели");
        if (PhotoStore.busy(context)) throw new IOException("Сначала завершите OCR фото");
    }

    static synchronized boolean installing(String id) {
        return active.containsKey(id);
    }

    /** Only invoked by an explicit, confirmed install/resume action. One job per model. */
    public static synchronized void install(Context context, String id) throws IOException {
        OcrModelPack pack = new OcrModelPack(context.getFilesDir(), id);
        requireIdle(context, id);
        Install job = new Install(id, pack);
        errors.remove(id);
        active.put(id, job);
        try {
            new Thread(job, "ocr-install-" + id).start();
        } catch (RuntimeException | Error failure) {
            active.remove(id);
            throw failure;
        }
    }

    public static synchronized void cancel(String id) {
        Install job = active.get(id);
        if (job != null) {
            job.cancelled = true;
            job.pack.cancel();
        }
    }

    public static synchronized JSONObject status(Context context) throws Exception {
        JSONObject state = new JSONObject()
                .put("selected", selected(context))
                .put("busy", PhotoStore.busy(context));
        String first = "", error = "";
        for (String id : PACKS) {
            Install job = active.get(id);
            OcrModelPack pack = job == null
                    ? new OcrModelPack(context.getFilesDir(), id) : job.pack;
            boolean ready = pack.ready();
            long partial = ready ? 0 : pack.partial();
            String problem = ready ? "" : errors.getOrDefault(id, "");
            if (first.isEmpty() && job != null) first = id;
            if (error.isEmpty()) error = problem;
            state.put(id, new JSONObject()
                    .put("source", source(id))
                    .put("ready", ready)
                    .put("active", job != null)
                    .put("total", pack.total)
                    .put("partial", partial)
                    .put("done", job != null ? job.done : ready ? pack.total : partial)
                    .put("stage", job == null ? "" : job.stage)
                    .put("error", problem));
        }
        return state.put("active", first).put("error", error);
    }

    private static final class Install implements Runnable {
        final String id;
        final OcrModelPack pack;
        volatile boolean cancelled;
        volatile long done;
        volatile String stage = "Проверяем файл";

        Install(String id, OcrModelPack pack) {
            this.id = id;
            this.pack = pack;
            done = pack.partial();
        }

        @Override
        public void run() {
            String error = "";
            try (Closeable held = pack.acquire()) {
                pack.prepare(
                        true,
                        () -> {
                            if (cancelled) throw new InterruptedException();
                        },
                        (bytes, total, phase) -> {
                            done = bytes;
                            stage = bytes == total || !"Готово".equals(phase)
                                    ? phase : "Проверяем файл";
                        });
            } catch (Exception failure) {
                // Never surface signed redirect URLs or server diagnostics to the WebView.
                String message = failure.getMessage();
                if ("Недостаточно места для модели и рабочего запаса".equals(message)
                        || "Контрольная сумма не совпала. Повторите загрузку".equals(message)
                        || "Сначала завершите загрузку модели".equals(message)) error = message;
                else error = "Проверьте сеть и повторите загрузку";
            } finally {
                synchronized (OcrModels.class) {
                    active.remove(id);
                    if (!cancelled && !error.isEmpty()) errors.put(id, error);
                }
            }
        }
    }
}
