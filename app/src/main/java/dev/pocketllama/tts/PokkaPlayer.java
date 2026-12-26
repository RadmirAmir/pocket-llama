package dev.pocketllama.tts;

import android.app.ActivityManager;
import android.content.*;
import android.media.*;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import dev.pocketllama.AiContentPolicy;
import dev.pocketllama.DistributionConfig;
import dev.pocketllama.I18n;
import dev.pocketllama.audio.SpeechFocus;
import dev.pocketllama.security.GateSession;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Foreground narration. AudioTrack applies backpressure to either isolated speech worker. */
public final class PokkaPlayer implements AutoCloseable {
    public interface Listener {
        void state(long ticket, String state, int part, int total, String error);
    }

    private static final int VOICE_RATE = 24000, RECORDING_RATE = 16000;

    private final Context context;
    private final VoiceProfiles profiles;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private volatile Session current;

    public PokkaPlayer(Context app, VoiceProfiles profiles, Listener listener) {
        context = app.getApplicationContext();
        this.profiles = profiles;
        this.listener = listener;
    }

    private static float speed(JSONObject args) {
        double value = args.optDouble("speed", 1);
        return Double.isFinite(value) ? (float) Math.min(1.5, Math.max(0.75, value)) : 1f;
    }

    // All controls and focus changes are serialized on the activity's main thread.
    public void control(JSONObject args) throws Exception {
        GateSession.requireOpen();
        long ticket = args.getLong("ticket");
        String command = args.getString("command");
        Session job = current;
        if ("start".equals(command)) {
            String language = args.getString("language"), voice = args.getString("voice");
            String engine = args.optString("engine", "auto");
            long audition = args.optLong("audition", 0);
            if (!language.matches("auto|ru|en")
                    || !engine.matches("auto|pokka")
                    || !voice.matches("m|f|mine")
                    || ticket < 1
                    || audition < 0
                    || (audition > 0 && !"mine".equals(voice)))
                throw new IOException(I18n.t("Проверьте параметры озвучки"));
            if ("mine".equals(voice) && audition == 0 && !profiles.available())
                throw new IOException(I18n.t("Сначала создайте голос"));
            String text = args.getString("text");
            boolean summary = args.optBoolean("summary");
            if (text.length() > (summary ? SpeechText.SUMMARY_LIMIT : SpeechText.TEXT_LIMIT))
                throw new IOException(I18n.t("Текст слишком длинный. Разделите его на части."));
            Session next = start(ticket, speed(args), VOICE_RATE);
            executor.execute(() -> next.run(text, summary, language, voice, audition, engine));
            return;
        }
        if (job == null || job.ticket != ticket) return;
        switch (command) {
            case "stop":
                stop();
                break;
            case "pause":
                job.pause();
                break;
            case "resume":
                if (job.paused) {
                    if (!job.requestFocus())
                        throw new IOException(I18n.t("Звук занят другим приложением"));
                    job.resumePlayback();
                    job.notifyState("playing", "");
                }
                break;
            case "speed":
                job.rate = speed(args);
                break;
            default:
                throw new IOException(I18n.t("Проверьте параметры озвучки"));
        }
    }

    /** Audition just the selected window. Never seek the original recording player. */
    public void previewClip(long ticket, VoiceEnrollment.Recording source) throws IOException {
        GateSession.requireOpen();
        if (ticket < 1 || source == null)
            throw new IOException(I18n.t("Проверьте параметры озвучки"));
        Session next = start(ticket, 1, RECORDING_RATE);
        executor.execute(() -> next.playClip(source));
    }

    private Session start(long ticket, float speed, int sampleRate) throws IOException {
        stop();
        Session next = new Session(ticket, speed, sampleRate);
        if (!next.requestFocus()) throw new IOException(I18n.t("Звук занят другим приложением"));
        current = next;
        next.notifyState("loading", "");
        main.postDelayed(next.watch, 5000);
        return next;
    }

    public void stop() {
        Session job = current;
        if (job != null) job.finish("stopped", "");
    }

    @Override
    public void close() {
        stop();
        executor.shutdownNow();
    }

    private final class Session {
        final long ticket, epoch = GateSession.epoch();
        final SpeechFocus focus;
        int sampleRate; // resolved once on the audio thread after reading the voice format
        volatile float rate;
        volatile boolean paused;
        private final Object controls = new Object();
        volatile Process process;
        volatile long lastData = SystemClock.elapsedRealtime();
        volatile int part, total;
        private AudioTrack track; // touched on the audio thread only
        private boolean active;
        private float applied = 1;
        private long written, nextMemoryCheck;
        private ZonosPolicy production;
        private int startFrames;
        private volatile boolean interruptedPlayback;

        Session(long ticket, float rate, int sampleRate) {
            this.ticket = ticket;
            this.rate = rate;
            this.sampleRate = sampleRate;
            focus =
                    new SpeechFocus(
                            context,
                            () -> {
                                if (current != this) return;
                                if (part == 0) stop();
                                else pause();
                            },
                            () -> {
                                if (current == this) stop();
                            });
        }

        boolean requestFocus() {
            return focus.acquire();
        }

        void pause() {
            if (part == 0 || paused) return;
            interruptedPlayback = true;
            paused = true;
            main.removeCallbacks(watch);
            focus.close();
            notifyState("paused", "");
        }

        void resumePlayback() {
            lastData = SystemClock.elapsedRealtime();
            synchronized (controls) {
                paused = false;
                controls.notifyAll();
            }
            main.removeCallbacks(watch);
            main.postDelayed(watch, 5000);
        }

        boolean cancelled() {
            return current != this || !GateSession.isOpen() || GateSession.epoch() != epoch;
        }

        void notifyState(String state, String error) {
            if (GateSession.isOpen() && GateSession.epoch() == epoch)
                listener.state(ticket, state, part, total, error);
        }

        final Runnable watch =
                new Runnable() {
                    public void run() {
                        if (current != Session.this) return;
                        if (!paused && SystemClock.elapsedRealtime() - lastData > 90000) {
                            finish("failed", I18n.t("Озвучка не отвечает. Повторите попытку."));
                        } else main.postDelayed(this, 5000);
                    }
                };

        void finish(String state, String error) {
            if (current != this) return;
            current = null;
            synchronized (controls) {
                controls.notifyAll();
            }
            main.removeCallbacks(watch);
            focus.close();
            Process child = process;
            // Process pipe cleanup can wait on a read or write. Never do this on the UI thread.
            if (child != null && child.isAlive())
                new Thread(child::destroyForcibly, "pokka-stop").start();
            notifyState(state, error);
        }

        void checkDevice() throws InterruptedException, ResourceLimit {
            if (cancelled() || Thread.currentThread().isInterrupted())
                throw new InterruptedException();
            long now = SystemClock.elapsedRealtime();
            if (now < nextMemoryCheck) return;
            nextMemoryCheck = now + 1500;
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            context.getSystemService(ActivityManager.class).getMemoryInfo(info);
            long reserve =
                    sampleRate == RECORDING_RATE
                            ? 4
                            : process != null
                                    ? 40
                                    : sampleRate == ZonosAssets.RATE
                                            ? ZonosAssets.RESERVE_MIB
                                            : 270;
            if (info.lowMemory || info.availMem < info.threshold + reserve * 1024 * 1024)
                throw new ResourceLimit(
                        "Недостаточно памяти для озвучки. Закройте другие приложения.");
            if (context.getSystemService(PowerManager.class).getCurrentThermalStatus()
                    >= PowerManager.THERMAL_STATUS_SEVERE)
                throw new ResourceLimit("Телефон перегрелся. Попробуйте позже.");
        }

        void playClip(VoiceEnrollment.Recording source) {
            byte[] clip = null;
            String error = "";
            try {
                checkDevice();
                clip = source.read16k();
                if (clip.length < 6 * sampleRate
                        || clip.length > 10 * sampleRate
                        || clip.length % 2 != 0) throw new IOException();
                total = 1;
                write(0, clip, clip.length);
                drain();
            } catch (InterruptedException stopped) {
                // A new range or a closed sheet cancels the previous clip.
            } catch (Exception failure) {
                error = I18n.t("Не удалось воспроизвести запись");
            } finally {
                if (clip != null) java.util.Arrays.fill(clip, (byte) 0);
                release(error);
            }
        }

        void run(
                String text,
                boolean summary,
                String language,
                String voice,
                long audition,
                String engine) {
            String error = "";
            byte[] request = null, profile = null;
            try {
                checkDevice();
                List<String> chunks = SpeechText.prepare(text, summary);
                // Check the full spoken text after Markdown removal. Individual audio parts
                // can split an instruction. No profile, model or worker is opened on rejection.
                if (DistributionConfig.isPlay(context)
                        && AiContentPolicy.blocks(String.join(" ", chunks), "mine".equals(voice)))
                    throw new ResourceLimit(AiContentPolicy.BLOCKED);
                long attempt = audition != 0 ? profiles.beginPreview(audition) : 0;
                if ("mine".equals(voice)) profile = profiles.read(audition);
                boolean zonos =
                        profile == null
                                ? !"pokka".equals(engine)
                                        && ZonosPolicy.retryAllowed(SystemClock.elapsedRealtime())
                                        && ZonosAssets.recommended(context)
                                : VoiceProfiles.isZonos(profile);
                if (zonos) {
                    if (profile == null) {
                        production = new ZonosPolicy();
                        startFrames = ZonosPolicy.START_FRAMES;
                    }
                    sampleRate = ZonosAssets.RATE;
                    nextMemoryCheck = 0;
                    checkDevice();
                    chunks = ZonosText.normalize(chunks, language, I18n.language());
                }
                total = chunks.size();
                request =
                        new JSONObject()
                                .put("language", language)
                                .put("fallback", I18n.language())
                                .put("voice", voice)
                                .put("chunks", new JSONArray(chunks))
                                .toString()
                                .getBytes(StandardCharsets.UTF_8);
                File bundle =
                        zonos
                                ? ZonosAssets.prepare(
                                        context,
                                        false,
                                        this::cancelled,
                                        copied -> lastData = SystemClock.elapsedRealtime())
                                : PokkaAssets.prepare(context, this::cancelled);
                checkDevice();
                process =
                        PokkaAssets.start(
                                context, bundle, profile == null ? "" : "personal", zonos);
                checkDevice();
                try (OutputStream input = process.getOutputStream()) {
                    if (profile != null) {
                        input.write(profile);
                        java.util.Arrays.fill(profile, (byte) 0);
                    }
                    input.write(request);
                }
                java.util.Arrays.fill(request, (byte) 0);
                try (InputStream audio = new BufferedInputStream(process.getInputStream(), 16384)) {
                    SpeechFrames.read(audio, total, this::write);
                }
                if (!process.waitFor(3, TimeUnit.SECONDS) || process.exitValue() != 0)
                    throw new IOException();
                drain();
                if (attempt != 0 && !cancelled()) profiles.completedPreview(attempt);
            } catch (InterruptedException cancelled) {
                // Cancellation drops all queued audio and never becomes an error toast.
            } catch (ResourceLimit limited) {
                error = I18n.t(limited.getMessage());
            } catch (IllegalArgumentException invalid) {
                error = I18n.t("Введите текст для озвучки");
            } catch (Exception failure) {
                error = I18n.t("Не удалось озвучить текст. Попробуйте ещё раз.");
            } finally {
                if (profile != null) java.util.Arrays.fill(profile, (byte) 0);
                if (request != null) java.util.Arrays.fill(request, (byte) 0);
                Process child = process;
                process = null;
                if (child != null && child.isAlive()) child.destroyForcibly();
                release(error);
            }
        }

        void drain() throws Exception {
            if (production != null
                    && written > 0
                    && written < track.getBufferSizeInFrames()
                    && android.os.Build.VERSION.SDK_INT < 31) {
                track.setBufferSizeInFrames((int) written);
            }
            startFrames = 0; // A short final utterance may not fill the initial buffer.
            while (Integer.toUnsignedLong(track.getPlaybackHeadPosition()) < written) {
                syncControls();
                if (active && part == 0) playing(0);
                Thread.sleep(16);
            }
        }

        void playing(int index) {
            if (index + 1 == part) return;
            part = index + 1;
            main.post(
                    () -> {
                        if (current == this && !paused) notifyState("playing", "");
                    });
        }

        void release(String detail) {
            if (track != null) {
                try {
                    track.pause();
                    track.flush();
                } catch (IllegalStateException ignored) {
                }
                track.release();
            }
            main.post(() -> finish(detail.isEmpty() ? "ended" : "failed", detail));
        }

        void syncControls() throws Exception {
            checkDevice();
            if (paused) {
                if (active) {
                    track.pause();
                    active = false;
                }
                // Both resume and cancellation notify us. Test again under the lock
                // so an immediate resume cannot be lost between pause() and wait().
                synchronized (controls) {
                    while (paused && !cancelled()) controls.wait();
                }
                checkDevice();
            }
            float desired = rate;
            if (written < startFrames) return;
            if (desired != applied) {
                track.setPlaybackParams(
                        new PlaybackParams().allowDefaults().setSpeed(desired).setPitch(1));
                applied = desired;
            }
            if (!active && written > 0) {
                track.play();
                active = true;
            }
        }

        void write(int index, byte[] pcm, int bytes) throws Exception {
            checkDevice();
            if (production != null && !interruptedPlayback)
                production.arrived(SystemClock.elapsedRealtime(), bytes / 2);
            if (track == null) {
                int min =
                        AudioTrack.getMinBufferSize(
                                sampleRate,
                                AudioFormat.CHANNEL_OUT_MONO,
                                AudioFormat.ENCODING_PCM_16BIT);
                if (min < 0) throw new IOException();
                track =
                        new AudioTrack.Builder()
                                .setAudioAttributes(SpeechFocus.ATTRIBUTES)
                                .setAudioFormat(
                                        new AudioFormat.Builder()
                                                .setSampleRate(sampleRate)
                                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                                .build())
                                .setBufferSizeInBytes(
                                        Math.max(
                                                min * 2,
                                                startFrames > 0 ? startFrames * 2 : sampleRate / 3))
                                .setTransferMode(AudioTrack.MODE_STREAM)
                                .build();
                if (startFrames > 0) {
                    startFrames = Math.min(startFrames, track.getBufferSizeInFrames());
                    // The app schedules play() itself. Avoid a second device-level threshold
                    // blocking a short clip, a route change, or an underrun recovery.
                    if (android.os.Build.VERSION.SDK_INT >= 31) track.setStartThresholdInFrames(1);
                }
            }
            int pos = 0;
            while (pos < bytes) {
                syncControls();
                int count = track.write(pcm, pos, bytes - pos, AudioTrack.WRITE_NON_BLOCKING);
                if (count < 0) throw new IOException();
                if (count == 0) {
                    if (!active && written > 0) startFrames = 0;
                    Thread.sleep(12);
                    continue;
                }
                written += count / 2;
                pos += count;
                lastData = SystemClock.elapsedRealtime();
                if (!active && written >= startFrames) syncControls();
                if (active) playing(index);
            }
            if (production != null) production.sent(SystemClock.elapsedRealtime());
        }
    }

    private static final class ResourceLimit extends Exception {
        ResourceLimit(String reason) {
            super(reason);
        }
    }
}
