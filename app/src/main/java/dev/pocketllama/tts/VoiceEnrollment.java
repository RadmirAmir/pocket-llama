package dev.pocketllama.tts;

import android.app.ActivityManager;
import android.content.Context;
import android.media.AudioRecord;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import dev.pocketllama.I18n;
import dev.pocketllama.audio.Microphone;
import dev.pocketllama.security.GateSession;

import java.io.*;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Records five seconds in the foreground or reads a bounded section of an encrypted note. Raw PCM
 * and the candidate never go through WebView, a temporary file or argv.
 */
public final class VoiceEnrollment implements AutoCloseable {
    public interface Listener {
        void state(long id, String state, int progress, int level, String error);
    }

    public interface Recording {
        byte[] read16k() throws Exception;
    }

    private final Context context;
    private final VoiceProfiles profiles;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService queue = Executors.newSingleThreadExecutor();
    private volatile Task current;

    public VoiceEnrollment(Context context, VoiceProfiles profiles, Listener listener) {
        this.context = context.getApplicationContext();
        this.profiles = profiles;
        this.listener = listener;
    }

    public boolean busy() {
        return current != null;
    }

    public void start(long id, Recording recording) throws IOException {
        start(id, recording, false);
    }

    public void start(long id, Recording recording, boolean pokka) throws IOException {
        GateSession.requireOpen();
        if (id < 1 || current != null)
            throw new IOException(I18n.t("Сначала завершите текущую задачу"));
        profiles.discard();
        Task job = new Task(id, recording, pokka);
        current = job;
        main.postDelayed(job.timeout, 75000);
        queue.execute(job);
    }

    public void cancel() {
        Task job = current;
        current = null;
        if (job != null) {
            main.removeCallbacks(job.timeout);
            Process child = job.process;
            if (child != null && child.isAlive())
                new Thread(child::destroyForcibly, "voice-stop").start();
        }
        profiles.discard();
    }

    @Override
    public void close() {
        cancel();
        queue.shutdownNow();
    }

    private static final class Problem extends Exception {
        Problem(String text) {
            super(text);
        }
    }

    private final class Task implements Runnable {
        final long id;
        final long epoch = GateSession.epoch();
        final Recording recording;
        final boolean pokka;
        volatile Process process;
        int rate = 16000;
        final Runnable timeout = () -> timedOut();

        Task(long id, Recording recording, boolean pokka) {
            this.id = id;
            this.recording = recording;
            this.pokka = pokka;
        }

        boolean cancelled() {
            return current != this || !GateSession.isOpen() || epoch != GateSession.epoch();
        }

        void check() throws InterruptedException {
            if (cancelled() || Thread.currentThread().isInterrupted())
                throw new InterruptedException();
        }

        void timedOut() {
            if (current != this) return;
            cancel();
            listener.state(
                    id, "failed", 0, 0, I18n.t("Не удалось создать голос. Попробуйте ещё раз."));
        }

        void notifyState(String state, int progress, int level) {
            main.post(
                    () -> {
                        if (!cancelled()) listener.state(id, state, progress, level, "");
                    });
        }

        void checkDevice() throws Problem, InterruptedException {
            check();
            ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
            context.getSystemService(ActivityManager.class).getMemoryInfo(memory);
            if (memory.lowMemory || memory.availMem < memory.threshold + 220L * 1024 * 1024)
                throw new Problem("Недостаточно памяти для озвучки. Закройте другие приложения.");
            if (context.getSystemService(PowerManager.class).getCurrentThermalStatus()
                    >= PowerManager.THERMAL_STATUS_SEVERE)
                throw new Problem("Телефон перегрелся. Попробуйте позже.");
        }

        @Override
        public void run() {
            byte[] pcm = null;
            byte[] output = new byte[VoiceProfiles.MAX_BYTES + 1];
            byte[] result = null;
            String error = "";
            try {
                checkDevice();
                boolean zonos = !pokka && ZonosAssets.recommended(context);
                if (recording == null) {
                    for (int n = 3; n > 0; n--) {
                        notifyState("countdown", n, 0);
                        for (int i = 0; i < 10; i++) {
                            check();
                            Thread.sleep(100);
                        }
                    }
                    check();
                    pcm = capture(zonos);
                } else {
                    notifyState("encoding", 0, 0);
                    pcm = recording.read16k();
                }
                checkDevice();
                if (pcm.length < rate * 6 || pcm.length > rate * 10 || pcm.length % 2 != 0)
                    throw new Problem("Нужно от трёх до пяти секунд речи");
                notifyState("encoding", 0, 0);
                File bundle =
                        zonos
                                ? ZonosAssets.prepare(context, true, this::cancelled, null)
                                : PokkaAssets.prepare(context, this::cancelled);
                checkDevice();
                process =
                        PokkaAssets.start(
                                context, bundle, rate == 24000 ? "encode24" : "encode16", zonos);
                check();
                try (OutputStream pipe = process.getOutputStream()) {
                    pipe.write(pcm);
                }
                Arrays.fill(pcm, (byte) 0);
                int n = 0;
                try (InputStream in = process.getInputStream()) {
                    while (n < output.length) {
                        int size = in.read(output, n, output.length - n);
                        if (size < 0) break;
                        n += size;
                        check();
                    }
                }
                if (!process.waitFor(4, TimeUnit.SECONDS)) throw new IOException();
                if (process.exitValue() == 2)
                    throw new Problem("Слишком тихо. Подойдите ближе к микрофону.");
                if (process.exitValue() == 3)
                    throw new Problem("Звук перегружен. Отодвиньте микрофон.");
                if (process.exitValue() != 0) throw new IOException();
                check();
                result = Arrays.copyOf(output, n);
                VoiceProfiles.verify(result);
                if (VoiceProfiles.isZonos(result) != zonos) throw new IOException();
            } catch (InterruptedException stopped) {
                // Stale tasks never deliver their result to the next unlocked session.
            } catch (Problem problem) {
                error = problem.getMessage();
            } catch (Exception failure) {
                error = "Не удалось создать голос. Попробуйте ещё раз.";
            } finally {
                if (pcm != null) Arrays.fill(pcm, (byte) 0);
                Arrays.fill(output, (byte) 0);
                Process child = process;
                process = null;
                if (child != null && child.isAlive()) child.destroyForcibly();
                byte[] profile = result;
                String message = error;
                main.post(() -> finish(profile, message));
            }
        }

        void finish(byte[] candidate, String error) {
            try {
                if (current != this) return;
                main.removeCallbacks(timeout);
                if (cancelled()) {
                    current = null;
                    return;
                }
                current = null;
                if (candidate != null && error.isEmpty()) {
                    try {
                        profiles.stage(id, candidate);
                        listener.state(id, "ready", 100, 0, "");
                        return;
                    } catch (IOException invalid) {
                        error = "Не удалось создать голос. Попробуйте ещё раз.";
                    }
                }
                listener.state(id, "failed", 0, 0, I18n.t(error));
            } finally {
                if (candidate != null) Arrays.fill(candidate, (byte) 0);
            }
        }

        private byte[] capture(boolean zonos) throws Exception {
            AudioRecord mic;
            try {
                mic =
                        zonos
                                ? Microphone.open(context, 16000)
                                : Microphone.open(context, 24000, 16000);
            } catch (IOException failure) {
                throw new Problem(failure.getMessage());
            }
            byte[] clip = null;
            boolean complete = false;
            try {
                rate = mic.getSampleRate();
                clip = new byte[rate * 10];
                int got = 0, next = 0;
                check();
                mic.startRecording();
                if (mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
                    throw new Problem("Не удалось открыть микрофон");
                long until = SystemClock.elapsedRealtime() + 8500;
                while (got < clip.length) {
                    check();
                    int n =
                            mic.read(
                                    clip,
                                    got,
                                    Math.min(rate / 5, clip.length - got),
                                    AudioRecord.READ_NON_BLOCKING);
                    if (n < 0 || SystemClock.elapsedRealtime() >= until)
                        throw new Problem("Не удалось открыть микрофон");
                    if (n == 0) {
                        Thread.sleep(12);
                        continue;
                    }
                    got += n;
                    if (got >= next) {
                        int peak = 0;
                        for (int i = Math.max(0, got - rate / 5); i + 1 < got; i += 2)
                            peak =
                                    Math.max(
                                            peak,
                                            Math.abs(
                                                    (short)
                                                            ((clip[i] & 255)
                                                                    | (clip[i + 1] << 8))));
                        notifyState(
                                "listening", 100 * got / clip.length, Math.min(100, peak / 170));
                        next = got + rate / 5;
                    }
                }
                complete = true;
                return clip;
            } catch (SecurityException revoked) {
                throw new Problem(Microphone.PERMISSION);
            } finally {
                if (!complete && clip != null) Arrays.fill(clip, (byte) 0);
                try {
                    mic.stop();
                } catch (IllegalStateException | SecurityException ignored) {
                } finally {
                    mic.release();
                }
            }
        }
    }
}
