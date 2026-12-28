package dev.pocketllama.video;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;

import dev.pocketllama.DistributionConfig;
import dev.pocketllama.InferenceService;
import dev.pocketllama.photo.PhotoStore;
import dev.pocketllama.security.Vault;
import dev.pocketllama.voice.*;

import org.json.JSONObject;

import java.io.*;
import java.util.Locale;
import java.util.concurrent.*;

/** Foreground pipeline: network -> encrypted container -> encrypted PCM -> ASR. */
public final class VideoImportService extends Service {
    public static final String START = "dev.pocketllama.video.IMPORT",
            CANCEL = "dev.pocketllama.video.CANCEL";
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private volatile boolean cancelled;
    private volatile VideoDownloader downloader;
    private boolean submitted, saveMp4, publisherMedia;
    private VoiceStore store;
    private String id;
    private long nextProgress, nextResourceCheck;

    private void cancel() {
        cancelled = true;
        VideoDownloader current = downloader;
        if (current != null) current.cancel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || CANCEL.equals(intent.getAction())) {
            cancel();
            if (!submitted) stopSelf();
            return START_NOT_STICKY;
        }
        if (submitted) return START_NOT_STICKY;
        id = intent.getStringExtra("id");
        if (id == null || !START.equals(intent.getAction()) || !Vault.ready(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        Notification notice =
                VoiceNotifications.build(
                        this, "Подготовка импорта видео…", VideoImportService.class, CANCEL);
        if (DistributionConfig.isPlay(this))
            startForeground(6, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else if (Build.VERSION.SDK_INT >= 34)
            startForeground(6, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(6, notice);
        submitted = true;
        executor.execute(this::run);
        return START_NOT_STICKY;
    }

    public static File media(Context c, String id) {
        File audio = VoiceStore.audio(c, id);
        return new File(audio.getParentFile(), id + ".media");
    }

    public static boolean alive(Context c) {
        java.util.List<ActivityManager.RunningAppProcessInfo> list =
                c.getSystemService(ActivityManager.class).getRunningAppProcesses();
        if (list != null)
            for (ActivityManager.RunningAppProcessInfo p : list)
                if (p.processName.equals(c.getPackageName() + ":video")) return true;
        return false;
    }

    private void guard() throws Exception {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedException();
        long now = SystemClock.elapsedRealtime();
        if (now < nextResourceCheck) return;
        if (getSystemService(PowerManager.class).getCurrentThermalStatus()
                >= PowerManager.THERMAL_STATUS_SEVERE)
            throw new IOException("Телефон перегрелся. Продолжите после охлаждения");
        if (Vault.root(this).getUsableSpace() < 64L * 1024 * 1024)
            throw new IOException(
                    "На телефоне осталось слишком мало места. Освободите память и повторите");
        nextResourceCheck = now + 250;
    }

    private boolean heartbeat() throws Exception {
        guard();
        return SystemClock.elapsedRealtime() >= nextProgress;
    }

    private void publish(String detail, double fraction) {
        nextProgress = SystemClock.elapsedRealtime() + 800;
        store.state(id, "downloading", detail, fraction);
        getSystemService(NotificationManager.class)
                .notify(
                        6,
                        VoiceNotifications.build(this, detail, VideoImportService.class, CANCEL));
    }

    private void downloadProgress(long done, long total) throws Exception {
        if (!heartbeat()) return;
        String reached = String.format(Locale.ROOT, "%.1f МБ", done / 1048576.0);
        String target =
                total > 0 ? String.format(Locale.ROOT, " из %.1f МБ", total / 1048576.0) : "";
        publish(
                "Загрузка аудио · " + reached + target,
                total > 0 ? (saveMp4 ? 0.35 : 0.7) * Math.min(1, (double) done / total) : 0);
    }

    private void run() {
        boolean began = false;
        try {
            if (PhotoStore.busy(this)) throw new IOException("Сначала завершите OCR фото");
            store = new VoiceStore(this);
            store.startJob(id, "downloading");
            began = true;
            JSONObject job = store.videoJob(id);
            String raw = job.optString("video_url");
            String url = VideoUrl.parse(raw);
            String reference = job.optString("video_reference");
            publisherMedia = !reference.isEmpty();
            boolean play = DistributionConfig.isPlay(this);
            if (publisherMedia) {
                // Re-check the two addresses independently on every restart. This path always
                // uses the generic HTTPS downloader, never the single-video extractor.
                if (!play || job.optInt("video_authorized") != 1
                        || !reference.equals(VideoUrl.youtube(reference))
                        || !VideoUrl.isPublisherMedia(raw) || !PlayVideoPolicy.canDownload(url))
                    throw new IOException(VideoDownloader.FILE_REQUIRED);
            } else if (play) {
                if (job.optInt("video_authorized") != 1) throw new IOException(VideoDownloader.FILE_REQUIRED);
                url = PersonalVideo.downloadUrl(this, url);
                if (url == null) throw new IOException(VideoDownloader.FILE_REQUIRED);
                String stage = job.optString("video_stage");
                saveMp4 = ("queued_mp4".equals(stage) || "downloaded_mp4".equals(stage))
                        && VideoUrl.youtube(url) != null;
            }
            prepareAudio(url, job);
            if (!cancelled) startRecognition();
        } catch (Throwable e) {
            if (began)
                try {
                    String reason =
                            e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    store.state(
                            id,
                            "interrupted",
                            cancelled
                                    ? "Загрузка остановлена. Можно повторить; завершённое аудио"
                                            + " сохранено."
                                    : "Импорт видео прерван: " + reason,
                            0);
                } catch (Throwable ignored) {
                }
        } finally {
            try {
                if (store != null) store.close();
            } finally {
                new Handler(Looper.getMainLooper())
                        .post(
                                () -> {
                                    stopForeground(STOP_FOREGROUND_REMOVE);
                                    stopSelf();
                                });
            }
        }
    }

    private void prepareAudio(String url, JSONObject job) throws Exception {
        PowerManager.WakeLock wake =
                getSystemService(PowerManager.class)
                        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, getPackageName() + ":video");
        wake.acquire(TimeUnit.HOURS.toMillis(6));
        try {
            startService(new Intent(this, InferenceService.class).setAction(InferenceService.STOP));
            try (ModelLease lease = ModelLease.await(getFilesDir(), this::guard)) {
                guard();
                File original = media(this, id), audio = VoiceStore.audio(this, id);
                String stage = job.optString("video_stage");
                String mp4 = stage.endsWith("_saved") ? "_saved" : stage.endsWith("_failed") ? "_failed" : "";
                long samples;
                if (audio.isFile()) {
                    try (PcmFile pcm = new PcmFile(audio, false, Vault.key(this))) {
                        samples = pcm.samples();
                    }
                } else {
                    long duration = job.optLong("video_duration");
                    String downloaded = saveMp4 ? "downloaded_mp4" : "downloaded" + mp4;
                    if (!original.isFile() || !downloaded.equals(job.optString("video_stage")))
                        duration = download(url, original);
                    if (saveMp4) mp4 = saveCopy(url, original);
                    samples = decode(original, audio, duration);
                }
                if (samples < 8000)
                    throw new IOException("В ролике слишком мало звука для распознавания");
                guard();
                store.videoReady(id, samples, mp4);
                original.delete();
                new File(original.getParentFile(), original.getName() + ".part").delete();
            }
        } finally {
            if (wake.isHeld()) wake.release();
        }
    }

    private long download(String url, File original) throws Exception {
        original.delete();
        publish("Готовим загрузчик видео…", 0);
        String personalUrl = !publisherMedia && DistributionConfig.isPlay(this) ? VideoUrl.youtube(url) : null;
        VideoRuntime runtime = VideoRuntime.prepare(this, this::guard, personalUrl);
        VideoDownloader worker = new VideoDownloader(runtime);
        downloader = worker;
        try {
            guard();
            publish("Получаем название и аудиодорожку…", 0);
            JSONObject info;
            if (personalUrl != null) {
                info = worker.downloadWithMetadata(
                        personalUrl, original, Vault.key(this),
                        data -> recordMetadata(personalUrl, data), this::downloadProgress);
            } else {
                info = worker.inspect(url, (done, total) -> guard());
                recordMetadata(url, info);
                long total = info.optLong("filesize", info.optLong("filesize_approx", 0));
                worker.download(url, original, Vault.key(this), total, this::downloadProgress);
            }
            long duration = durationMs(info);
            ContentValues stage = new ContentValues();
            stage.put("video_stage", saveMp4 ? "downloaded_mp4" : "downloaded");
            store.update(id, stage);
            guard();
            return duration;
        } finally {
            downloader = null;
            worker.cancel();
        }
    }

    private static long durationMs(JSONObject info) {
        return Math.max(0, Math.round(info.optDouble("duration", 0) * 1000));
    }

    private void recordMetadata(String url, JSONObject info) throws Exception {
        guard();
        long duration = durationMs(info);
        if (publisherMedia) {
            // Do not leak a signed file name, host or title into the library or exports.
            ContentValues metadata = new ContentValues();
            metadata.put("video_duration", duration);
            store.update(id, metadata);
        } else {
            String title = info.optString("title", "Видео").replaceAll("[\\p{Cntrl}]", " ").trim();
            store.videoMetadata(
                    id,
                    title.isEmpty() ? "Видео" : title,
                    info.optString("extractor_key", VideoUrl.host(url)),
                    duration);
        }
    }

    // Only a newly authorized direct import can request a public Downloads
    // copy. A missing video track must not discard the downloaded speech.
    private String saveCopy(String url, File original) throws Exception {
        File video = new File(original.getParentFile(), original.getName() + ".video");
        boolean saved = false;
        try {
            guard();
            VideoRuntime runtime = VideoRuntime.prepare(this, this::guard, url);
            VideoDownloader worker = new VideoDownloader(runtime, true);
            downloader = worker;
            publish("Загрузка видео для MP4…", 0.35);
            long available = VideoDownloader.MAX_BYTES - original.length();
            worker.downloadWithMetadata(url, video, Vault.key(this), info -> {
                if (info.optLong("filesize", info.optLong("filesize_approx", 0)) > available)
                    throw new IOException("MP4 size");
            }, (done, expected) -> {
                if (done > available) throw new IOException("MP4 size");
                if (heartbeat())
                    publish("Загрузка видео для MP4…",
                            0.35 + (expected > 0 ? 0.3 * Math.min(1, (double) done / expected) : 0));
            });
            guard();
            publish("Сохранение MP4…", 0.65);
            PersonalMp4.save(this, original, video, id, this::guard);
            saved = true;
        } catch (InterruptedException stopped) {
            throw stopped;
        } catch (Exception unavailable) {
            guard();
        } finally {
            VideoDownloader worker = downloader;
            downloader = null;
            if (worker != null) worker.cancel();
            video.delete();
            new File(video.getParentFile(), video.getName() + ".part").delete();
        }
        ContentValues update = new ContentValues();
        String status = saved ? "_saved" : "_failed";
        update.put("video_stage", "downloaded" + status);
        store.update(id, update);
        return status;
    }

    private long decode(File original, File audio, long duration) throws Exception {
        publish("Подготовка звука для распознавания…", 0.7);
        try (EncryptedMediaSource source = new EncryptedMediaSource(original, Vault.key(this))) {
            return AudioImporter.decode(
                    this,
                    source,
                    audio,
                    n -> {
                        if (heartbeat())
                            publish(
                                    "Подготовка аудио · " + VoiceStore.time(n / 16),
                                    duration > 0
                                            ? 0.7 + 0.3 * Math.min(1, (double) (n / 16) / duration)
                                            : 0.7);
                    });
        }
    }

    private void startRecognition() {
        try {
            startForegroundService(
                    new Intent(this, SpeechService.class)
                            .setAction(SpeechService.PROCESS)
                            .putExtra("id", id));
        } catch (Exception e) {
            store.state(
                    id, "interrupted", "Аудио сохранено. Нажмите «Продолжить распознавание».", 0);
        }
    }

    @Override
    public void onTimeout(int startId, int fgsType) {
        // Android 15+ gives us only seconds. VoiceStore.recover handles an interrupted job.
        cancel();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        cancel();
        executor.shutdownNow();
        super.onDestroy();
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
