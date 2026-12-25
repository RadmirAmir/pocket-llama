package dev.pocketllama.models;

import android.app.*;
import android.content.*;
import android.os.*;

import dev.pocketllama.DistributionConfig;
import dev.pocketllama.I18n;
import dev.pocketllama.MemorySnapshot;
import dev.pocketllama.core.GgufReader;
import dev.pocketllama.security.GateSession;
import dev.pocketllama.voice.VoiceActivity;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/** User-initiated model transfer. A worker owns all file, network and wake-lock operations. */
public final class ModelDownloadService extends Service {
    public static final String START = "model.download", PAUSE = "model.pause";
    private static final int NOTICE = 480;
    private static final long LIMIT = TimeUnit.HOURS.toMillis(2);
    private static final AtomicReference<Job> active = new AtomicReference<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Job job;

    private static final class Status {
        final String state, stage, error;
        final long done, total;

        Status(String state, String stage, String error, long done, long total) {
            this.state = state;
            this.stage = stage;
            this.error = error;
            this.done = done;
            this.total = total;
        }

        JSONObject json(String id) throws JSONException {
            return new JSONObject()
                    .put("active", true)
                    .put("id", id)
                    .put("state", state)
                    .put("stage", stage)
                    .put("done", done)
                    .put("total", total)
                    .put("error", error);
        }
    }

    private static final class Job {
        final String id;
        final VerifiedDownload transfer = new VerifiedDownload();
        final long deadline = SystemClock.elapsedRealtime() + LIMIT;
        volatile Status status = new Status("downloading", "Подготавливаем загрузку", "", 0, 0);
        volatile boolean paused;
        long nextSave;

        Job(String id) {
            this.id = id;
        }

        void pause() {
            paused = true;
            transfer.cancel();
        }

        void check() throws Exception {
            if (paused) throw new InterruptedException();
            if (SystemClock.elapsedRealtime() > deadline)
                throw new IOException("Загрузка приостановлена по времени. Можно продолжить");
        }
    }

    private static File stateFile(Context c) {
        return new File(c.getFilesDir(), "model-downloads/job.json");
    }

    public static JSONObject snapshot(Context c) throws Exception {
        Job current = active.get();
        if (current != null) return current.status.json(current.id);
        File file = stateFile(c);
        if (file.isFile())
            try (InputStream in = new FileInputStream(file)) {
                JSONObject stored =
                        new JSONObject(
                                new String(ModelCatalog.read(in, 16384), StandardCharsets.UTF_8));
                stored.put("active", false);
                String state = stored.optString("state");
                if ("downloading".equals(state) || "verifying".equals(state))
                    stored.put("state", "paused").put("stage", "Можно продолжить загрузку");
                return stored;
            } catch (IOException | JSONException ignored) {
                // The resumable offset comes from the .part file, never from the progress label.
            }
        return new JSONObject().put("active", false).put("state", "idle");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || PAUSE.equals(intent.getAction())) {
            if (job != null) job.pause();
            else stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        if (job != null) return START_NOT_STICKY;
        String id = intent.getStringExtra("id");
        if (!START.equals(intent.getAction()) || id == null || !GateSession.isOpen()) {
            stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        Job run = new Job(id);
        if (!active.compareAndSet(null, run)) {
            stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        job = run;
        try {
            getSystemService(NotificationManager.class)
                    .createNotificationChannel(
                            new NotificationChannel(
                                    "models",
                                    I18n.t("Загрузка моделей"),
                                    NotificationManager.IMPORTANCE_LOW));
            startForeground(NOTICE, notification(run.status));
            executor.execute(() -> download(run));
        } catch (RuntimeException denied) {
            active.compareAndSet(run, null);
            job = null;
            stopSelfResult(startId);
        }
        return START_NOT_STICKY;
    }

    private void download(Job run) {
        PowerManager.WakeLock wake = null;
        try {
            run.check();
            CatalogRepository repo = new CatalogRepository(this);
            ModelCatalog.Entry entry = repo.load().find(run.id);
            if (entry.minAppCode > DistributionConfig.code(this))
                throw new IOException("Обновите Pocket для этой модели");
            if (!CatalogRepository.capacity(MemorySnapshot.capture(this)).compatible(entry))
                throw new IOException("Для этой модели недостаточно оперативной памяти");
            File part = repo.partial(entry);
            run.status =
                    new Status("downloading", run.status.stage, "", part.length(), entry.bytes);
            persist(run);
            wake =
                    getSystemService(PowerManager.class)
                            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Pocket:ModelDownload");
            wake.acquire(LIMIT);
            run.transfer.transfer(
                    entry.url,
                    entry.bytes,
                    entry.sha256,
                    part,
                    repo.target(entry),
                    (n, t, s) -> progress(run, n, t, s),
                    run::check,
                    candidate -> {
                        if (!GgufReader.read(candidate).architecture().equals(entry.architecture))
                            throw new IOException("Неподдерживаемая архитектура модели");
                    });
            repo.markInstalled(entry);
            run.status =
                    new Status(
                            "done",
                            "Модель готова. Выберите её в настройках",
                            "",
                            entry.bytes,
                            entry.bytes);
        } catch (Exception e) {
            boolean paused = run.paused || e instanceof InterruptedException;
            String error = e.getMessage();
            // Provider errors may contain transient redirect URLs.
            if (error == null || error.contains("://") || error.length() > 512)
                error = "Проверьте сеть и повторите загрузку";
            Status last = run.status;
            run.status =
                    new Status(
                            paused ? "paused" : "error",
                            paused ? "Можно продолжить загрузку" : "Загрузка остановлена",
                            paused ? "" : error,
                            last.done,
                            last.total);
        } finally {
            try {
                persist(run);
            } finally {
                if (wake != null && wake.isHeld()) wake.release();
                main.post(
                        () -> {
                            active.compareAndSet(run, null);
                            if (job != run) return;
                            job = null;
                            stopForeground(STOP_FOREGROUND_REMOVE);
                            stopSelf();
                        });
            }
        }
    }

    private void progress(Job run, long done, long total, String stage) {
        String state = "Проверяем файл".equals(stage) ? "verifying" : "downloading";
        boolean transition = !state.equals(run.status.state);
        run.status = new Status(state, stage, "", done, total);
        // Notification/UI still receive half-second updates. Avoid fsync per update.
        if (transition || SystemClock.elapsedRealtime() >= run.nextSave) persist(run);
        if (!run.paused)
            getSystemService(NotificationManager.class).notify(NOTICE, notification(run.status));
    }

    private void persist(Job run) {
        run.nextSave = SystemClock.elapsedRealtime() + 5000;
        try {
            CatalogRepository.write(
                    stateFile(this),
                    run.status.json(run.id).toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            // A failed progress write must not invalidate an intact transfer.
        }
    }

    private Notification notification(Status status) {
        Intent open = new Intent(this, VoiceActivity.class).putExtra("screen", "settings");
        PendingIntent content =
                PendingIntent.getActivity(
                        this,
                        NOTICE,
                        open,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent pause =
                PendingIntent.getService(
                        this,
                        NOTICE + 1,
                        new Intent(this, ModelDownloadService.class).setAction(PAUSE),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        long done = status.done, total = status.total;
        String units = I18n.language().equals("en") ? " MB" : " МБ";
        return new Notification.Builder(this, "models")
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(I18n.t("Pocket · модель"))
                .setContentText(
                        I18n.status(status.stage)
                                + (total > 0
                                        ? " · " + done / 1048576 + " / " + total / 1048576 + units
                                        : ""))
                .setContentIntent(content)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(
                        100,
                        total > 0 ? (int) Math.min(100, done * 100 / total) : 0,
                        total <= 0 || status.state.equals("verifying"))
                .addAction(
                        new Notification.Action.Builder(null, I18n.t("Приостановить"), pause)
                                .build())
                .build();
    }

    @Override
    public void onDestroy() {
        if (job != null) job.pause();
        job = null;
        executor.shutdown();
        super.onDestroy();
    }

    @Override
    public void onTimeout(int startId, int fgsType) {
        if (job != null) job.pause();
        stopSelf();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
