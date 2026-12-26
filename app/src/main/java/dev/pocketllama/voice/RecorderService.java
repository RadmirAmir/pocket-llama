package dev.pocketllama.voice;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.media.*;
import android.os.*;

import dev.pocketllama.InferenceService;
import dev.pocketllama.audio.Microphone;

import java.io.*;
import java.util.concurrent.*;

/** Encrypted recording is authoritative. Live inference is optional and runs in :speechLive. */
public final class RecorderService extends Service {
    public static final String RECORD = "dev.pocketllama.voice.RECORD",
            STOP = "dev.pocketllama.voice.STOP_RECORD",
            PAUSE = "dev.pocketllama.voice.PAUSE";
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Object pauseLock = new Object();
    private volatile boolean stop, paused, silenced;
    private volatile AudioRecord mic;
    private Future<?> task;
    private VoiceStore store;
    private String id;
    private PowerManager.WakeLock wake;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (action == null || STOP.equals(action)) {
            stop = true;
            unblock();
            if (task == null) stopSelf();
            return START_NOT_STICKY;
        }
        if (PAUSE.equals(action)) {
            if (task == null) stopSelf();
            else togglePause();
            return START_NOT_STICKY;
        }
        if (task != null) return START_NOT_STICKY;
        if (!RECORD.equals(action)
                || !dev.pocketllama.security.Vault.ready(this)
                || checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED
                || VoiceState.busy) {
            stopSelf();
            return START_NOT_STICKY;
        }
        id = intent.getStringExtra("id");
        if (id == null || !id.matches("[a-f0-9-]{36}")) {
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            if (Build.VERSION.SDK_INT >= 34)
                startForeground(
                        2,
                        VoiceNotifications.build(
                                this, "Запись начинается…", RecorderService.class, STOP),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            else
                startForeground(
                        2,
                        VoiceNotifications.build(
                                this, "Запись начинается…", RecorderService.class, STOP));
            VoiceState.samples = 0;
            VoiceState.liveText = "";
            VoiceState.id = id;
            VoiceState.level = 0;
            VoiceState.paused = paused = stop = false;
            VoiceState.recording = VoiceState.busy = true;
            VoiceState.changed();
            task = executor.submit(this::record);
        } catch (RuntimeException e) {
            finishRecording();
        }
        return START_NOT_STICKY;
    }

    private void togglePause() {
        synchronized (pauseLock) {
            if (stop || !VoiceState.recording) return;
            paused = !paused;
            VoiceState.paused = paused;
            if (mic != null)
                try {
                    if (paused) mic.stop();
                    else mic.startRecording();
                } catch (IllegalStateException | SecurityException e) {
                    stop = true;
                }
            pauseLock.notifyAll();
        }
        VoiceState.changed();
    }

    private void record() {
        boolean began = false;
        String reason = "Запись сохранена. Нажмите «Распознать».";
        PcmFile file = null;
        LiveSpeechClient live = null;
        boolean clean = false;
        short[] block = new short[2048];
        try {
            if (stop || dev.pocketllama.photo.PhotoStore.busy(this)) return;
            store = new VoiceStore(this);
            store.startJob(id, "recording");
            began = true;
            startService(new Intent(this, InferenceService.class).setAction(InferenceService.STOP));
            File path = VoiceStore.audio(this, id);
            if (path.getParentFile().getUsableSpace() < 64 * 1024 * 1024L)
                throw new IOException("Недостаточно места для записи");
            wake =
                    getSystemService(PowerManager.class)
                            .newWakeLock(
                                    PowerManager.PARTIAL_WAKE_LOCK, getPackageName() + ":recorder");
            wake.acquire(6 * 60 * 60 * 1000L);
            AudioRecord recorder = openMicrophone();
            file = new PcmFile(path, true, dev.pocketllama.security.Vault.key(this));
            live = LiveSpeechClient.start(this, id, store);
            capture(recorder, file, path, block, live);
            clean = true;
        } catch (SecurityException revoked) {
            reason = Microphone.PERMISSION;
        } catch (Exception | OutOfMemoryError | LinkageError e) {
            reason =
                    "Запись завершена: "
                            + (e.getMessage() == null
                                    ? e.getClass().getSimpleName()
                                    : e.getMessage());
        } finally {
            java.util.Arrays.fill(block, (short) 0);
            try {
                releaseMicrophone();
                boolean complete = false;
                if (file != null) {
                    long samples = file.samples();
                    try {
                        file.close();
                        store.samples(id, samples);
                        if (clean && live != null) complete = live.finish(samples);
                    } catch (Exception e) {
                        reason = "Проверьте свободное место: " + e.getMessage();
                    }
                }
                if (began) {
                    try {
                        store.finishRecording(id, complete, reason);
                    } catch (RuntimeException | OutOfMemoryError failure) {
                        // Publishing text is optional. Never sacrifice a durable recording.
                        store.finishRecording(id, false, reason);
                    }
                }
            } finally {
                try {
                    if (live != null) live.close();
                    if (store != null) store.close();
                } finally {
                    finishRecording();
                }
            }
        }
    }

    private AudioRecord openMicrophone() throws IOException {
        AudioRecord recorder = Microphone.open(this, 16000);
        mic = recorder;
        recorder.registerAudioRecordingCallback(
                getMainExecutor(),
                new AudioManager.AudioRecordingCallback() {
                    @Override
                    public void onRecordingConfigChanged(
                            java.util.List<AudioRecordingConfiguration> configs) {
                        if (mic != recorder) return;
                        try {
                            AudioRecordingConfiguration c =
                                    recorder.getActiveRecordingConfiguration();
                            silenced = c != null && c.isClientSilenced();
                        } catch (IllegalStateException ignored) {
                        }
                    }
                });

        return recorder;
    }

    private void releaseMicrophone() {
        AudioRecord m;
        synchronized (pauseLock) {
            stop = true;
            m = mic;
            mic = null;
        }
        if (m == null) return;
        try {
            m.stop();
        } catch (IllegalStateException | SecurityException ignored) {
        } finally {
            m.release();
        }
    }

    private void capture(
            AudioRecord recorder, PcmFile file, File path, short[] block, LiveSpeechClient live)
            throws Exception {
        synchronized (pauseLock) {
            if (!stop
                    && !paused
                    && recorder.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
                recorder.startRecording();
        }
        long checkpoint = 0;
        while (!stop && !Thread.currentThread().isInterrupted()) {
            if (paused) {
                file.checkpoint();
                store.state(id, "paused", "Пауза · " + VoiceStore.time(file.samples() / 16), 0);
                synchronized (pauseLock) {
                    while (paused && !stop) pauseLock.wait();
                }
                checkpoint = 0;
                continue;
            }
            if (silenced)
                throw new IOException(
                        "Android заглушил микрофон (например, из-за звонка). Сохранённая запись"
                                + " не потеряна");
            int count = recorder.read(block, 0, block.length, AudioRecord.READ_BLOCKING);
            if (count <= 0) {
                if (stop || paused) continue;
                throw new IOException("Чтение микрофона прервано: " + count);
            }
            file.append(block, count);
            if (live != null) live.offer(block, count);
            VoiceState.samples = file.samples();
            double sum = 0;
            for (int j = 0; j < count; j++) sum += (double) block[j] * block[j];
            VoiceState.level = (float) Math.min(1, Math.sqrt(sum / count) / 12000.0);
            long now = SystemClock.elapsedRealtime();
            if (now - checkpoint > 2000) {
                file.checkpoint();
                store.samples(id, file.samples());
                String text = "Запись · " + VoiceStore.time(file.samples() / 16);
                store.state(id, "recording", text, 0);
                getSystemService(NotificationManager.class)
                        .notify(
                                2,
                                VoiceNotifications.build(this, text, RecorderService.class, STOP));
                checkpoint = now;
                if (path.getParentFile().getUsableSpace() < 64 * 1024 * 1024L)
                    throw new IOException("Мало свободного места: запись остановлена и сохранена");
            }
            if (file.samples() >= 16000L * 6 * 3600)
                throw new IOException(
                        "Достигнут лимит непрерывной записи 6 часов; запись сохранена");
        }
    }

    private void finishRecording() {
        if (wake != null && wake.isHeld()) wake.release();
        getMainExecutor()
                .execute(
                        () -> {
                            VoiceState.recording = VoiceState.busy = VoiceState.paused = false;
                            task = null;
                            silenced = false;
                            VoiceState.level = 0;
                            VoiceState.liveText = "";
                            VoiceState.id = "";
                            VoiceState.changed();
                            stopForeground(STOP_FOREGROUND_REMOVE);
                            stopSelf();
                        });
    }

    private void unblock() {
        paused = false;
        synchronized (pauseLock) {
            pauseLock.notifyAll();
        }
        AudioRecord m = mic;
        if (m != null)
            try {
                m.stop();
            } catch (Exception ignored) {
            }
    }

    @Override
    public void onDestroy() {
        stop = true;
        unblock();
        executor.shutdown();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }
}
