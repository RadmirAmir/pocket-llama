package dev.pocketllama.voice;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.os.*;

import dev.pocketllama.InferenceService;
import dev.pocketllama.models.TinyAsrModels;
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
    private boolean constrained;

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
                String engine = job.getString("asr_engine");
                if (!VoiceStore.CURRENT_ASR.equals(engine) && !VoiceStore.TINY_ASR.equals(engine))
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
        boolean tiny = VoiceStore.TINY_ASR.equals(job.getString("asr_engine"));
        File models =
                SpeechAssets.prepare(this, diarize && speakersPending && !nemotron, !tiny, this::guard);
        RecognizerFactory factory;
        if (tiny) {
            String language = job.getString("asr_language");
            progress("Загрузка TinyASR…", 0);
            File weights = TinyAsrModels.prepare(this, language, this::guard);
            File vad = TinyAsrModels.vad(this);
            File binary = new File(getApplicationInfo().nativeLibraryDir, TinyAsrRecognizer.EXECUTABLE);
            String code = TinyAsrModels.nativeLanguage(language);
            factory = () -> new TinyAsrRecognizer(binary, weights, vad, code);
        } else {
            factory = () -> new SpeechModels.Asr(models, 2);
        }
        try (PcmFile audio = new PcmFile(path, false, Vault.key(this))) {
            if (audio.samples() < 8000) throw new IOException("Запись короче половины секунды");
            guard();
            boolean vadPending = job.getInt("vad_done") == 0;
            if (diarize && speakersPending && nemotron && canOverlap(audio.samples())) {
                parallel(audio, path, models, vadPending, factory);
                return;
            }
            if (vadPending)
                vad(audio, models, (end, total) -> timedProgress("Поиск речи", end, total, 0, 0.08));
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
            progress(tiny ? "Загрузка TinyASR…" : "Загрузка GigaAM v4…", 0.32);
            transcribe(
                    audio,
                    factory,
                    parts(diarize),
                    (end, total) -> timedProgress("Распознавание", end, total, 0.32, 0.68));
        }
    }

    private boolean canOverlap(long samples) {
        return samples >= 30L * PcmFile.RATE
                && !constrained
                && Runtime.getRuntime().availableProcessors() >= 4
                && memory.availMem >= 2048L * 1024 * 1024
                && !getSystemService(ActivityManager.class).isLowRamDevice();
    }

    private void parallel(PcmFile audio, File path, File models, boolean vadPending,
            RecognizerFactory factory) throws Exception {
        File weights = DiarizationAssets.prepare(this, this::guard);
        // Leave headroom for the two ASR threads and the rest of the system.
        int speakerThreads = Runtime.getRuntime().availableProcessors() >= 8
                        && getSystemService(PowerManager.class).getCurrentThermalStatus()
                                == PowerManager.THERMAL_STATUS_NONE
                ? 3 : 2;
        CombinedProgress status = new CombinedProgress(audio.samples(), vadPending);
        ParallelSpeech.run(
                () -> {
                    // Independent encrypted readers keep each sequential decryption cache hot.
                    checkCancelled();
                    try (PcmFile input = new PcmFile(path, false, Vault.key(this))) {
                        if (input.samples() != audio.samples()) throw new EOFException();
                        return nemotron(
                                input,
                                weights,
                                speakerThreads,
                                this::checkCancelled,
                                (end, total) -> status.speakers = end);
                    }
                },
                segments -> {
                    store.speakerSegments(id, segments);
                    status.saved = true;
                },
                delayed -> {
                    if (vadPending) vad(audio, models, status::update);
                    status.detecting = false;
                    status.update(0, audio.samples());
                    delayed.yieldIfNeeded();
                    transcribe(audio, factory, delayed, status::update);
                    status.update(audio.samples(), audio.samples());
                },
                parts(true),
                status::refresh,
                () -> constrained);
    }

    // Only the speaker counter crosses threads. The normal service worker owns all UI writes.
    private final class CombinedProgress {
        final long total;
        volatile long speakers;
        long recognized;
        boolean detecting, saved;

        CombinedProgress(long total, boolean detecting) {
            this.total = total;
            this.detecting = detecting;
        }

        void update(long end, long total) throws Exception {
            recognized = end;
            refresh();
        }

        void refresh() throws Exception {
            if (!heartbeat()) return;
            long labeled = saved ? 100 : Math.min(99, speakers * 100 / total);
            String text = (detecting ? "Поиск речи " : "Распознавание ")
                    + recognized * 100 / total + "% · Спикеры " + labeled + "%";
            double speech = detecting ? .08 * recognized / total : .08 + .46 * recognized / total;
            publish(text, Math.min(.99, speech + .46 * labeled / 100));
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

    private void checkCancelled() throws InterruptedException {
        if (cancelled || Thread.currentThread().isInterrupted())
            throw new InterruptedException("Остановлено");
    }

    private void guard() throws Exception {
        checkCancelled();
        long now = SystemClock.elapsedRealtime();
        if (now < nextResources) return;
        PowerManager power = getSystemService(PowerManager.class);
        int thermal = power.getCurrentThermalStatus();
        if (thermal >= PowerManager.THERMAL_STATUS_SEVERE)
            throw new IOException("Телефон перегрелся. Дайте ему остыть и продолжите обработку");
        getSystemService(ActivityManager.class).getMemoryInfo(memory);
        if (memory.lowMemory || memory.availMem < 768L * 1024 * 1024)
            throw new IOException(
                    "Недостаточно свободной RAM. Закройте тяжёлые приложения и продолжите");
        constrained = thermal >= PowerManager.THERMAL_STATUS_MODERATE
                || memory.availMem < 1280L * 1024 * 1024
                || power.isPowerSaveMode();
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

    private void vad(PcmFile audio, File models, Transcription.Progress progress) throws Exception {
        long total = audio.samples();
        SpeechRegions regions = checkpoints.beginRegions(total);
        float[] block = new float[512];
        SpeechRegions.VadLevel level = new SpeechRegions.VadLevel();
        try (SpeechModels.Vad vad = new SpeechModels.Vad(models)) {
            for (long pos = 0; pos < total; pos += block.length) {
                if (pos % 16384 == 0) progress.update(pos, total);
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
        List<SpeakerDiarization.Segment> segments =
                nemotron(
                        audio,
                        DiarizationAssets.prepare(this, this::guard),
                        2,
                        this::guard,
                        (end, total) -> timedProgress("Nemotron", end, total, 0.08, 0.24));
        guard();
        store.speakerSegments(id, segments);
    }

    private static List<SpeakerDiarization.Segment> nemotron(
            PcmFile audio,
            File weights,
            int threads,
            SpeakerDiarization.Guard guard,
            SpeakerDiarization.Progress progress)
            throws Exception {
        try (NemotronDiarizer model = new NemotronDiarizer(weights, threads)) {
            return SpeakerDiarization.run(audio.samples(), audio::readInto, model, guard, progress);
        }
    }

    private Transcription.Checkpoints parts(boolean diarize) {
        return new Transcription.Checkpoints() {
            @Override
            public boolean contains(int part) {
                return store.partDone(id, part);
            }

            @Override
            public void commit(
                    int part, List<SpeechRecognizer.Word> words, long startMs, long endMs)
                    throws Exception {
                store.part(id, part, words, diarize, startMs, endMs);
            }
        };
    }

    private interface RecognizerFactory {
        SpeechRecognizer open() throws Exception;
    }

    private void transcribe(
            PcmFile audio,
            RecognizerFactory factory,
            Transcription.Checkpoints parts,
            Transcription.Progress progress)
            throws Exception {
        try (SpeechRecognizer asr = factory.open()) {
            activeAsr = asr;
            try (Cursor regions = store.regions(id)) {
                Transcription transcription =
                        new Transcription(
                                audio.samples(),
                                audio::readInto,
                                asr,
                                parts,
                                this::guard,
                                progress);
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
