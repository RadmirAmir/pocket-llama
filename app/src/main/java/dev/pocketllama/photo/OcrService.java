package dev.pocketllama.photo;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.os.*;

import dev.pocketllama.*;
import dev.pocketllama.voice.*;

import org.json.*;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/** One foreground document queue, private OCR process, shared heavyweight-model lease. */
public final class OcrService extends Service {
    public static final String START = "dev.pocketllama.photo.OCR",
            CANCEL = "dev.pocketllama.photo.CANCEL";
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private Future<?> task;
    private volatile Thread runningThread;
    private volatile boolean cancelled;
    private volatile OcrEngine engine;
    private volatile OpenOcrEngine open;
    private volatile SuryaRuntime ovis;
    private volatile OcrModelPack modelPack;
    private String downloadEngine;
    private volatile SuryaPipeline surya;
    private volatile SuryaAssets assets;
    private String id, pageId;
    private PhotoStore store;
    private DocumentStore documents;
    private PowerManager.WakeLock wake;
    private long started, pageStarted, lastProgress;
    private String currentPhase = "";
    private long phaseStartedAt;

    private void cancelWork() {
        cancelled = true;
        OcrEngine active = engine;
        SuryaPipeline pipeline = surya;
        SuryaAssets download = assets;
        OpenOcrEngine light = open;
        SuryaRuntime quality = ovis;
        OcrModelPack pack = modelPack;
        if (light != null) light.cancel();
        if (quality != null) quality.cancel();
        if (pack != null) pack.cancel();
        if (active != null) active.cancel();
        if (pipeline != null) pipeline.cancel();
        if (download != null) download.cancel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!dev.pocketllama.security.Vault.ready(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent == null || CANCEL.equals(intent.getAction())) {
            cancelWork();
            Thread t = runningThread;
            if (t != null) t.interrupt();
            if (task == null) stopSelf();
            return START_NOT_STICKY;
        }
        if (task != null) return START_NOT_STICKY;
        id = intent.getStringExtra("id");
        downloadEngine = intent.getStringExtra("downloadEngine");
        started = SystemClock.elapsedRealtime();
        getSystemService(NotificationManager.class)
                .createNotificationChannel(
                        new NotificationChannel(
                                "photos",
                                I18n.t("Локальный сканер документов"),
                                NotificationManager.IMPORTANCE_LOW));
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(
                    7,
                    notification("Подготовка локального OCR"),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST);
        else startForeground(7, notification("Подготовка локального OCR"));
        task = executor.submit(this::run);
        return START_NOT_STICKY;
    }

    private void run() {
        runningThread = Thread.currentThread();
        try {
            store = new PhotoStore(this);
            documents = new DocumentStore(this);
            JSONObject document = documents.get(id);
            if (!"processing".equals(document.optString("state"))) return;
            try (VoiceStore voices = new VoiceStore(this)) {
                if (voices.anyBusy())
                    throw new IOException("Сначала завершите запись или обработку речи");
            }
            check();
            wake =
                    getSystemService(PowerManager.class)
                            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, getPackageName() + ":ocr");
            wake.acquire(DOCUMENT_TIMEOUT + 60000);
            startService(new Intent(this, InferenceService.class).setAction(InferenceService.STOP));
            String chosen = document.optString("engine");
            try (ModelLease lease = ModelLease.await(getFilesDir(), this::check);
                    Closeable pack = PhotoStore.OPEN.equals(chosen) || PhotoStore.OVIS.equals(chosen)
                            ? new OcrModelPack(getFilesDir(), chosen).acquire() : null) {
                processDocument(document);
            }
        } catch (Throwable failure) {
            Thread.interrupted();
            interruptDocument(failure);
        } finally {
            try {
                if (store != null) store.finishJob();
            } catch (Exception ignored) {
                // PhotoStore.recover() also clears a stale reservation on the next launch.
            }
            runningThread = null;
            if (wake != null && wake.isHeld()) wake.release();
            new Handler(Looper.getMainLooper())
                    .post(
                            () -> {
                                stopForeground(STOP_FOREGROUND_REMOVE);
                                stopSelf();
                            });
        }
    }

    private void interruptDocument(Throwable failure) {
        if (pageId != null) {
            try {
                interruptPage(
                        cancelled ? "Остановлено. Готовые области сохранены." : message(failure));
            } catch (Exception ignored) {
                // A damaged page must not prevent the independent document checkpoint.
            }
        }
        if (documents != null) {
            try {
                documents.progress(
                        id,
                        "interrupted",
                        cancelled
                                ? "Остановлено. Готовые страницы и области сохранены; можно"
                                        + " продолжить."
                                : "Обработка прервана. " + message(failure),
                        0);
            } catch (Exception ignored) {
                // A future document read can recover an abandoned job.
            }
        }
    }

    private void interruptPage(String reason) throws Exception {
        store.progress(pageId, "interrupted", reason, 0, Collections.emptyList(), false);
        pageId = null;
    }

    @FunctionalInterface
    private interface Recognizer {
        void run(JSONObject page, int index, int total) throws Exception;
    }

    private void processDocument(JSONObject document) throws Exception {
        boolean details = "details".equals(document.optString("task"));
        String chosen = details ? "surya" : document.optString("engine", PhotoStore.BILINGUAL);
        if (PhotoStore.OPEN.equals(chosen)) {
            File root = preparePack(chosen);
            check();
            try (OpenOcrEngine light = new OpenOcrEngine(root)) {
                open = light;
                processPages(
                        document,
                        chosen,
                        false,
                        (page, index, total) ->
                                linePage(light::recognize, chosen, page, index, total));
            } finally {
                open = null;
            }
        } else if (PhotoStore.OVIS.equals(chosen)) {
            File root = preparePack(chosen);
            status("Загружаем OvisOCR3", 0);
            File model = new File(root, "models/" + OcrModelPack.MODEL);
            String prompt =
                    new String(
                            java.nio.file.Files.readAllBytes(
                                    new File(root, OcrModelPack.PROMPT).toPath()),
                            java.nio.charset.StandardCharsets.UTF_8);
            try (SuryaRuntime runtime =
                    new SuryaRuntime(this, model, this::check, OcrModelPack.PROJECTOR)) {
                ovis = runtime;
                processPages(
                        document,
                        chosen,
                        false,
                        (page, index, total) -> ovisPage(runtime, prompt, page, index, total));
            } finally {
                ovis = null;
            }
        } else if ("surya".equals(chosen)) {
            File model = prepareSurya();
            check();
            try (SuryaPipeline pipeline = new SuryaPipeline(this, store, this::check)) {
                surya = pipeline;
                processPages(
                        document,
                        chosen,
                        details,
                        (page, index, total) -> {
                            SuryaPipeline.Progress reporter = suryaProgress(details, index, total);
                            if (details) pipeline.details(pageId, model, reporter);
                            else pipeline.page(pageId, model, reporter);
                        });
            } finally {
                surya = null;
            }
        } else {
            if (!PhotoStore.isPaddle(chosen)) throw new IOException("Неизвестный движок");
            boolean english = PhotoStore.ENGLISH.equals(chosen);
            File models = OcrAssets.prepare(this, english, this::check);
            check();
            try (OcrEngine paddle = new OcrEngine(models, english)) {
                engine = paddle;
                processPages(
                        document,
                        chosen,
                        false,
                        (page, index, total) ->
                                linePage(paddle::recognize, chosen, page, index, total));
            } finally {
                engine = null;
            }
        }
    }

    private File preparePack(String chosen) throws Exception {
        OcrModelPack pack = new OcrModelPack(getFilesDir(), chosen);
        modelPack = pack;
        try {
            status("Проверяем файлы OCR", 0);
            return pack.prepare(
                    chosen.equals(downloadEngine),
                    this::check,
                    (done, total, stage) ->
                            status(
                                    stage
                                            + " · "
                                            + ((done + 999999) / 1000000)
                                            + " / "
                                            + ((total + 999999) / 1000000)
                                            + " МБ",
                                    0));
        } catch (IOException failure) {
            check();
            throw new IOException(
                    "Модель OCR не готова. Повторите загрузку или выберите встроенный PaddleOCR.",
                    failure);
        } finally {
            modelPack = null;
        }
    }

    private void ovisPage(
            SuryaRuntime runtime, String prompt, JSONObject page, int index, int total)
            throws Exception {
        SuryaPipeline.Progress progress = suryaProgress(false, index, total);
        long start = SystemClock.elapsedRealtime();
        int[] dimensions = ScanImages.dimensions(page);
        Bitmap input = ScanImages.render(store.image(pageId, false), page, 2048);
        String raw;
        try {
            raw =
                    runtime.request(
                            input,
                            prompt,
                            false,
                            false,
                            8192,
                            SuryaImageSize.Task.PAGE,
                            null,
                            (stage, message) -> progress.update(message, .1));
        } catch (SuryaRuntime.Incomplete incomplete) {
            check();
            throw new IOException(
                    "OvisOCR3 не завершила страницу. Разделите её или выберите OpenOCRv2.",
                    incomplete);
        } finally {
            input.recycle();
        }
        check();
        JSONArray blocks = OvisPage.parse(raw, dimensions[0], dimensions[1]);
        JSONObject performance =
                new JSONObject()
                        .put("recognition_ms", SystemClock.elapsedRealtime() - start)
                        .put("requests", new JSONArray().put(runtime.metrics()));
        JSONObject analysis =
                new JSONObject()
                        .put("version", "ovisocr3-structured-v1")
                        .put("width", dimensions[0])
                        .put("height", dimensions[1])
                        .put("blocks", blocks)
                        .put("ocrComplete", true)
                        .put("performance", performance);
        check();
        store.analysis(
                pageId,
                "done",
                "Текст распознан. Сверьте важные цифры со снимком.",
                1,
                analysis,
                PhotoStore.OVIS);
    }

    private File prepareSurya() throws Exception {
        SuryaAssets download = new SuryaAssets(this);
        assets = download;
        try {
            check();
            return download.prepare(
                    (done, total, stage) ->
                            status(
                                    stage
                                            + " · "
                                            + (done / 1048576)
                                            + " / "
                                            + (total / 1048576)
                                            + " МБ",
                                    0));
        } finally {
            assets = null;
        }
    }

    private void processPages(JSONObject doc, String chosen, boolean details, Recognizer recognizer)
            throws Exception {
        JSONArray all = doc.getJSONArray("pages");
        JSONArray pages = details ? new JSONArray().put(doc.getString("taskPage")) : all;
        int total = pages.length();
        if (total == 0) throw new IOException("Добавьте страницы документа");
        int finished = 0;
        String failure = "";
        for (int i = 0; i < total; i++) {
            check();
            String currentId = pages.getString(i);
            JSONObject page = store.metadata(currentId, false);
            if (page == null) throw new IOException("Фото не найдено");
            if (!details
                    && "done".equals(page.optString("state"))
                    && chosen.equals(page.optString("engine", PhotoStore.BILINGUAL))) {
                finished++;
                continue;
            }
            pageStarted = SystemClock.elapsedRealtime();
            checkResources(pageStarted);
            store.beginInService(currentId, details);
            pageId = currentId;
            try {
                check();
                recognizer.run(page, i, total);
                pageId = null;
                finished++;
            } catch (InterruptedException e) {
                throw e;
            } catch (Exception e) {
                check();
                failure = message(e);
                interruptPage("Страница прервана. " + failure);
                if (e instanceof IOException && !(e instanceof SuryaRuntime.Incomplete)) break;
            } finally {
                pageStarted = 0;
            }
        }

        // Last successful page has already committed. A late cancellation cannot undo it.
        if (details && finished == total) {
            finishDetails(all);
            return;
        }
        boolean done = finished == total;
        documents.progress(
                id,
                done ? "done" : "interrupted",
                done
                        ? "Документ распознан · " + finished + " стр. Проверьте важные цифры."
                        : "Готово страниц: "
                                + finished
                                + " / "
                                + total
                                + ". Можно продолжить. "
                                + failure,
                (double) finished / total);
    }

    private void finishDetails(JSONArray pages) throws Exception {
        boolean allDone = true;
        for (int i = 0; i < pages.length(); i++) {
            JSONObject page = store.metadata(pages.getString(i), false);
            if (page == null || !"done".equals(page.optString("state"))) {
                allDone = false;
                break;
            }
        }
        documents.progress(
                id,
                allDone ? "done" : "ready",
                "Сетки таблиц уточнены. Текст и ручные исправления сохранены.",
                allDone ? 1 : 0);
    }

    private SuryaPipeline.Progress suryaProgress(boolean details, int index, int total) {
        String prefix =
                (details ? "Уточнение рамок" : "Страница " + (index + 1) + " / " + total) + " · ";
        return new SuryaPipeline.Progress() {
            public void update(String message, double fraction) throws Exception {
                status(prefix + message, (index + fraction) / total);
            }

            public void phase(String phase, String message, double fraction, long since)
                    throws Exception {
                status(
                        prefix + message,
                        (index + fraction) / total,
                        "page:" + index + ":" + phase,
                        since);
            }
        };
    }

    @FunctionalInterface
    private interface LineReader {
        List<OcrEngine.Line> recognize(OcrRaster page, OcrEngine.Progress progress)
                throws Exception;
    }

    private void linePage(LineReader reader, String chosen, JSONObject page, int index, int total)
            throws Exception {
        Bitmap bitmap = ScanImages.render(store.image(pageId, false), page, 4096);
        OcrRaster raster;
        try {
            raster = ScanImages.raster(bitmap);
        } finally {
            bitmap.recycle();
        }
        check();
        List<OcrEngine.Line> lines =
                reader.recognize(
                        raster,
                        (done, count, partial) -> {
                            check();
                            long now = SystemClock.elapsedRealtime();
                            if (done != 0 && done != count && now - lastProgress <= 1000) return;
                            lastProgress = now;
                            String message =
                                    "Страница "
                                            + (index + 1)
                                            + " / "
                                            + total
                                            + " · строки "
                                            + done
                                            + " / "
                                            + count;
                            double progress = count == 0 ? 0 : (double) done / count;
                            store.progress(
                                    pageId, "processing", message, progress, partial, true, chosen);
                            status(message, (index + progress) / total);
                        });
        check();
        store.progress(
                pageId,
                "done",
                "Текст распознан. Сверьте важные цифры со снимком.",
                1,
                lines,
                true,
                chosen);
    }

    private void status(String message, double fraction) throws Exception {
        status(message, fraction, "status:" + message, System.currentTimeMillis());
    }

    private void status(String message, double fraction, String phase, long since)
            throws Exception {
        check();
        if (!phase.equals(currentPhase)) {
            currentPhase = phase;
            phaseStartedAt = since;
        }
        documents.progress(id, "processing", message, fraction, phase, phaseStartedAt);
        getSystemService(NotificationManager.class).notify(7, notification(message));
    }

    private static final long DOCUMENT_TIMEOUT = TimeUnit.HOURS.toMillis(2);
    private static final long PAGE_TIMEOUT = TimeUnit.MINUTES.toMillis(30);
    private final ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
    private long nextResourceCheck;

    private void check() throws Exception {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedException();
        long now = SystemClock.elapsedRealtime();
        if (now - started > DOCUMENT_TIMEOUT || pageStarted > 0 && now - pageStarted > PAGE_TIMEOUT)
            throw new IOException(
                    "Лимит времени обработки. Готовые области сохранены; продолжите после паузы");
        // Surya calls this on every token. Keep local cancellation immediate, limit IPC
        // to four samples per second plus a fresh reading before each page.
        if (now >= nextResourceCheck) checkResources(now);
    }

    private void checkResources(long now) throws IOException {
        if (getSystemService(PowerManager.class).getCurrentThermalStatus()
                >= PowerManager.THERMAL_STATUS_SEVERE)
            throw new IOException("Дайте телефону остыть и продолжите OCR");
        getSystemService(ActivityManager.class).getMemoryInfo(memory);
        if (memory.lowMemory || memory.availMem < 384L * 1024 * 1024)
            throw new IOException(
                    "Недостаточно свободной памяти. Закройте другие приложения и продолжите");
        nextResourceCheck = now + 250;
    }

    private static String message(Throwable e) {
        if (e instanceof InterruptedException) return "Можно продолжить распознавание.";
        if (e instanceof OutOfMemoryError) return "Недостаточно памяти для страницы.";
        if (e instanceof IOException || e instanceof IllegalArgumentException)
            return e.getMessage() == null ? "Повторите распознавание." : e.getMessage();
        return "Не удалось обработать страницу. Готовые результаты сохранены.";
    }

    private Notification notification(String text) {
        PendingIntent open =
                PendingIntent.getActivity(
                        this,
                        72,
                        new Intent(this, PhotoActivity.class).putExtra("id", id),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop =
                PendingIntent.getService(
                        this,
                        73,
                        new Intent(this, OcrService.class).setAction(CANCEL),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, "photos")
                .setSmallIcon(R.drawable.ic_llama)
                .setContentTitle(dev.pocketllama.I18n.t("Pocket · сканер"))
                .setContentText(dev.pocketllama.I18n.status(text))
                .setWhen(phaseStartedAt > 0 ? phaseStartedAt : System.currentTimeMillis())
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setContentIntent(open)
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .addAction(
                        new Notification.Action.Builder(
                                        null, dev.pocketllama.I18n.t("Остановить"), stop)
                                .build())
                .build();
    }

    @Override
    public void onTimeout(int startId, int fgsType) {
        // Android 15+ dataSync budget is shared across local jobs. Leave checkpoints intact.
        cancelWork();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        cancelWork();
        executor.shutdownNow();
        if (wake != null && wake.isHeld()) wake.release();
        super.onDestroy();
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
