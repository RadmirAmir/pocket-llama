package dev.pocketllama.voice;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.os.*;

import dev.pocketllama.InferenceService;
import dev.pocketllama.photo.PhotoStore;
import dev.pocketllama.security.Vault;

import org.json.JSONObject;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/** Own process is intentionally retired after each job, releasing ORT native RSS. */
public final class SpeechService extends Service {
    public static final String PROCESS = "dev.pocketllama.voice.PROCESS",
            CANCEL = "dev.pocketllama.voice.CANCEL_ASR";
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private volatile boolean cancelled;
    private volatile SpeechRecognizer activeAsr;
    private boolean submitted;
    private String id, importUri;
    private VoiceStore store;
    private RecognitionCheckpoints checkpoints;
    private final ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
    private long nextResources, nextHeartbeat;

    private void cancelWork() {
        cancelled = true;
        SpeechRecognizer recognizer = activeAsr;
        if (recognizer != null) recognizer.cancel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || CANCEL.equals(intent.getAction())) {
            cancelWork();
            if (!submitted) stopSelf();
            return START_NOT_STICKY;
        }
        if (submitted) return START_NOT_STICKY;
        id = intent.getStringExtra("id");
        if (id == null || !PROCESS.equals(intent.getAction()) || !Vault.ready(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        importUri = intent.getStringExtra("uri");
        Notification notification =
                VoiceNotifications.build(
                        this, "Подготовка распознавания…", SpeechService.class, CANCEL);
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(3, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST);
        else startForeground(3, notification);
        submitted = true;
        executor.execute(this::run);
        return START_NOT_STICKY;
    }

    private void run() {
        boolean began = false;
        try {
            if (PhotoStore.busy(this)) throw new IOException("Сначала завершите OCR фото");
            store = new VoiceStore(this);
            store.startJob(id, "processing");
            began = true;
            checkpoints = new RecognitionCheckpoints(store, id);
            int next = process();
            if (!cancelled
                    && (next == SummaryService.AUTO_HIGHLIGHTS
                            || next == SummaryService.AUTO_MODEL))
                startSummary(next == SummaryService.AUTO_HIGHLIGHTS);
        } catch (Throwable failure) {
            if (began) interrupted(failure);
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

    private int process() throws Exception {
        PowerManager.WakeLock wake =
                getSystemService(PowerManager.class)
                        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, getPackageName() + ":speech");
        wake.acquire(TimeUnit.HOURS.toMillis(6));
        try {
            startService(new Intent(this, InferenceService.class).setAction(InferenceService.STOP));
            try (ModelLease lease = ModelLease.await(getFilesDir(), this::guard)) {
                guard();
                JSONObject job = store.recognitionJob(id);
                if (!VoiceStore.CURRENT_ASR.equals(job.getString("asr_engine")))
                    throw new IOException(
                            "Для перехода на GigaAM v4 выберите «Распознать заново».");
                File path = VoiceStore.audio(this, id);
                importAudio(path, job.optString("source_uri"));
                recognize(job, path);
                guard();
                store.finishRecognition(id);
                return job.optString("video_url").isEmpty() ? 0 : job.optInt("auto_summary");
            }
        } finally {
            if (wake.isHeld()) wake.release();
        }
    }

    private void importAudio(File path, String saved) throws Exception {
        if (importUri == null && !path.isFile() && !saved.isEmpty()) importUri = saved;
        if (importUri == null) return;
        long samples =
                AudioImporter.decode(
                        this,
                        android.net.Uri.parse(importUri),
                        path,
                        n -> timedProgress("Импорт аудио", n, 0, 0, 0));
        store.samples(id, samples);
        importUri = null;
    }

    private void recognize(JSONObject job, File path) throws Exception {
        progress("Проверка встроенных речевых моделей…", 0);
        int expected = job.getInt("expected");
        boolean diarize = job.getInt("diarize") != 0 && expected != 1;
        boolean speakersPending = job.getInt("speakers_done") == 0;
        boolean nemotron = SpeakerDiarization.NEMOTRON.equals(job.getString("diarization_engine"));
        boolean asrPending = job.getInt("asr_done") == 0;
        if (!asrPending) return;
        File models =
                SpeechAssets.prepare(this, diarize && speakersPending && !nemotron, this::guard);
        try (PcmFile audio = new PcmFile(path, false, Vault.key(this))) {
            if (audio.samples() < 8000) throw new IOException("Запись короче половины секунды");
            guard();
            if (job.getInt("vad_done") == 0) vad(audio, models);
            if (speakersPending) {
                guard();
                if (diarize) {
                    if (nemotron) nemotronSpeakers(audio);
                    else speakers(audio, models, expected);
                }
                guard();
                store.flag(id, "speakers_done", true);
            }
            guard();
            transcribe(audio, models, diarize);
        }
    }

    private void interrupted(Throwable failure) {
        try {
            store.restorePartialTurns(id);
        } catch (Throwable ignored) {
            // Still release the busy state if rebuilding the transcript failed.
        }
        try {
            store.state(
                    id,
                    "interrupted",
                    cancelled
                            ? "Обработка остановлена. Можно продолжить с контрольной точки."
                            : "Обработка прервана: " + message(failure),
                    0);
        } catch (Throwable ignored) {
            // VoiceStore.recover can reconcile a stale worker on the next launch.
        }
    }

    private void startSummary(boolean highlights) {
        try {
            startForegroundService(
                    new Intent(this, SummaryService.class)
                            .setAction(SummaryService.START)
                            .putExtra(SummaryService.HIGHLIGHTS, highlights)
                            .putExtra("id", id));
        } catch (Exception e) {
            store.state(
                    id,
                    "done",
                    "Расшифровка готова. Нажмите «Создать конспект», чтобы продолжить.",
                    1);
        }
    }

    private void guard() throws Exception {
        if (cancelled || Thread.currentThread().isInterrupted())
            throw new InterruptedException("Остановлено");
        long now = SystemClock.elapsedRealtime();
        if (now < nextResources) return;
        if (getSystemService(PowerManager.class).getCurrentThermalStatus()
                >= PowerManager.THERMAL_STATUS_SEVERE)
            throw new IOException("Телефон перегрелся. Дайте ему остыть и продолжите обработку");
        getSystemService(ActivityManager.class).getMemoryInfo(memory);
        if (memory.lowMemory || memory.availMem < 768L * 1024 * 1024)
            throw new IOException(
                    "Недостаточно свободной RAM. Закройте тяжёлые приложения и продолжите");
        nextResources = now + 250;
    }

    private boolean heartbeat() throws Exception {
        guard();
        long now = SystemClock.elapsedRealtime();
        if (now < nextHeartbeat) return false;
        nextHeartbeat = now + 1000;
        return true;
    }

    private void progress(String text, double fraction) throws Exception {
        if (heartbeat()) publish(text, fraction);
    }

    private void timedProgress(String title, long samples, long total, double base, double extent)
            throws Exception {
        if (!heartbeat()) return;
        String text = title + " · " + VoiceStore.time(samples / 16);
        if (total > 0) text += " / " + VoiceStore.time(total / 16);
        publish(text, total > 0 ? base + extent * samples / total : base);
    }

    private void publish(String text, double fraction) {
        store.state(id, "processing", text, fraction);
        getSystemService(NotificationManager.class)
                .notify(3, VoiceNotifications.build(this, text, SpeechService.class, CANCEL));
    }

    private void vad(PcmFile audio, File models) throws Exception {
        long total = audio.samples();
        SpeechRegions regions = checkpoints.beginRegions(total);
        float[] block = new float[512];
        SpeechRegions.VadLevel level = new SpeechRegions.VadLevel();
        try (SpeechModels.Vad vad = new SpeechModels.Vad(models)) {
            for (long pos = 0; pos < total; pos += block.length) {
                if (pos % 16384 == 0) timedProgress("Поиск речи", pos, total, 0, 0.08);
                int count = audio.readInto(pos, block);
                level.adjust(block, count);
                regions.accept(vad.probability(block, count), count);
            }
            guard();
            regions.finish();
        } finally {
            Arrays.fill(block, 0f);
        }
        store.flag(id, "vad_done", true);
    }

    private void speakers(PcmFile audio, File models, int expected) throws Exception {
        SpeakerClusters clusters = new SpeakerClusters(expected);
        int existing = checkpoints.restore(clusters, this::guard);
        try (SpeechModels.Speaker speaker = new SpeechModels.Speaker(models, 2);
                Cursor regions = store.regions(id)) {
            int idx = 0;
            float[] window = new float[48000];
            while (regions.moveToNext()) {
                long begin = regions.getLong(1), end = regions.getLong(2);
                for (long pos = begin; pos < end; pos += 24000) {
                    int length = (int) Math.min(48000, end - pos);
                    if (length < 12800) break;
                    if (idx >= existing) {
                        guard();
                        float[] vector;
                        try {
                            if (audio.readInto(pos, window, length) != length)
                                throw new java.io.EOFException();
                            vector = speaker.embed(window, length);
                        } finally {
                            Arrays.fill(window, 0, length, 0f);
                        }
                        guard();
                        store.embedding(id, idx, pos / 16, (pos + length) / 16, vector);
                        clusters.add(vector);
                    }
                    idx++;
                    timedProgress("Спикеры", pos, audio.samples(), 0.08, 0.24);
                    if (pos + length >= end) break;
                }
            }
        }
        checkpoints.assign(clusters, this::guard);
    }

    private void nemotronSpeakers(PcmFile audio) throws Exception {
        progress("Загрузка Nemotron · спикеры…", 0.08);
        List<SpeakerDiarization.Segment> segments;
        try (NemotronDiarizer model =
                new NemotronDiarizer(DiarizationAssets.prepare(this, this::guard))) {
            segments =
                    SpeakerDiarization.run(
                            audio.samples(),
                            audio::readInto,
                            model,
                            this::guard,
                            (end, total) -> timedProgress("Nemotron", end, total, 0.08, 0.24));
        }
        guard();
        store.speakerSegments(id, segments);
    }

    private void transcribe(PcmFile audio, File models, boolean diarize) throws Exception {
        progress("Загрузка GigaAM v4…", 0.32);
        try (SpeechRecognizer asr = new SpeechModels.Asr(models, 2)) {
            activeAsr = asr;
            try (Cursor regions = store.regions(id)) {
                Transcription transcription =
                        new Transcription(
                                audio.samples(),
                                audio::readInto,
                                asr,
                                new Transcription.Checkpoints() {
                                    @Override
                                    public boolean contains(int part) {
                                        return store.partDone(id, part);
                                    }

                                    @Override
                                    public void commit(
                                            int part,
                                            List<SpeechRecognizer.Word> words,
                                            long startMs,
                                            long endMs)
                                            throws Exception {
                                        store.part(id, part, words, diarize, startMs, endMs);
                                    }
                                },
                                this::guard,
                                (end, total) ->
                                        timedProgress("Распознавание", end, total, 0.32, 0.68));
                while (regions.moveToNext()) {
                    transcription.accept(regions.getLong(1), regions.getLong(2));
                }
                transcription.finish();
            } finally {
                // The try-with-resources owner closes exactly once, including failures.
                activeAsr = null;
            }
        }
    }

    private static String message(Throwable e) {
        String m = e.getMessage();
        return m == null ? e.getClass().getSimpleName() : m;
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
        super.onDestroy();
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }
}
