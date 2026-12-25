package dev.pocketllama.tts;

import android.app.Activity;
import android.app.ActivityManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.WindowManager;

import dev.pocketllama.audio.Microphone;
import dev.pocketllama.security.GateSession;

import org.json.JSONObject;

import java.io.*;
import java.nio.charset.StandardCharsets;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/** Runs in a disposable, unprivileged, offline test APK on an empty emulator. */
public final class PokkaPlaybackActivity extends Activity {
    private static final String TAG = "PocketAudioTest";
    private final Handler main = new Handler(Looper.getMainLooper());
    private PokkaPlayer player;
    private dev.pocketllama.voice.RecordingPlaybackTest recording;
    private VoiceProfiles profiles;
    private VoiceEnrollment enrollment;
    private boolean began, paused, resumed, secondPart, top;
    private long started;
    private boolean foregroundObserved;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Log.i(TAG, "Starting playback activity");
        GateSession.unlock();
        try {
            try {
                android.media.AudioRecord mic = Microphone.open(this, 24000, 16000);
                mic.release();
                throw new AssertionError("Recording without microphone access");
            } catch (IOException denied) {
                if (!Microphone.PERMISSION.equals(denied.getMessage())) throw denied;
                Log.i(
                        TAG,
                        "PASS recorder and enrollment reject missing permission before audio"
                                + " setup");
            }
            SecretKey key = KeyGenerator.getInstance("AES").generateKey();
            profiles = new VoiceProfiles(getNoBackupFilesDir(), () -> key);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        player = new PokkaPlayer(this, profiles, this::event);
        enrollment =
                new VoiceEnrollment(
                        this,
                        profiles,
                        (id, status, percent, volume, error) -> {
                            if (status.equals("failed")) Log.e(TAG, "FAIL enrollment " + error);
                            if (status.equals("ready")) {
                                if (profiles.available())
                                    throw new AssertionError("Audition must be ephemeral");
                                main.post(() -> send(3, "start"));
                            }
                        });
        main.post(this::waitForFocus);
    }

    @Override
    public void onTopResumedActivityChanged(boolean isTop) {
        super.onTopResumedActivityChanged(isTop);
        Log.i(TAG, "Top activity " + isTop);
        top = isTop;
        if (!isTop) foregroundObserved = false;
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        Log.i(TAG, "Focused window " + hasFocus);
        if (!hasFocus) foregroundObserved = false;
    }

    // On API 35 the window can receive focus before ActivityManager reports a foreground UID,
    // particularly when a cold emulator recreates the activity during boot. Check both sides of
    // this boundary on successive samples before the first action. Never retry a playback step.
    private void waitForFocus() {
        if (began || isDestroyed() || isFinishing()) return;
        ActivityManager.RunningAppProcessInfo info = new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(info);
        boolean ready =
                top
                        && hasWindowFocus()
                        && info.importance
                                == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
        if (!ready || !foregroundObserved) {
            foregroundObserved = ready;
            main.postDelayed(this::waitForFocus, 400);
            return;
        }
        began = true;
        Log.i(TAG, "Top activity and window ready for playback importance=" + info.importance);
        recording = new dev.pocketllama.voice.RecordingPlaybackTest(this, () -> send(1, "start"));
        recording.start();
    }

    private void send(long ticket, String action) {
        try {
            JSONObject args = new JSONObject().put("command", action).put("ticket", ticket);
            if (action.equals("start")) {
                started = SystemClock.elapsedRealtime();
                args.put("voice", ticket == 1 ? "f" : "m")
                        .put("language", "auto")
                        .put("summary", ticket == 1)
                        .put(
                                "text",
                                ticket == 1
                                        ? "- Сегодня в Москве отличная погода. [#18]\n"
                                                + "- The sky is clear. [#19]"
                                        : "Проверка остановки воспроизведения. Вторая фраза.");
                if (ticket >= 3) args.put("voice", "mine").put("text", "У нас всё получилось.");
                if (ticket == 3) args.put("audition", 7);
            }
            if (action.equals("speed")) args.put("speed", 1.25);
            player.control(args);
        } catch (Exception failure) {
            Log.e(
                    TAG,
                    "FAIL control "
                            + action
                            + " "
                            + failure.getClass().getSimpleName()
                            + " top="
                            + top
                            + " window="
                            + hasWindowFocus()
                            + " at "
                            + failure.getStackTrace()[0]);
        }
    }

    private void event(long ticket, String state, int part, int total, String error) {
        Log.i(
                TAG,
                "session "
                        + ticket
                        + " "
                        + state
                        + " part "
                        + part
                        + "/"
                        + total
                        + " after "
                        + (SystemClock.elapsedRealtime() - started)
                        + " ms");
        if (state.equals("failed")) {
            Log.e(TAG, "FAIL " + error);
            return;
        }
        if (ticket == 1 && state.equals("playing") && !paused) {
            if (part != 1 || total != 2) {
                Log.e(TAG, "FAIL expected two clean sentences");
                return;
            }
            paused = true;
            main.post(() -> send(1, "pause"));
        } else if (ticket == 1 && state.equals("paused")) {
            main.postDelayed(
                    () -> {
                        send(1, "speed");
                        send(1, "resume");
                    },
                    400);
        } else if (ticket == 1 && state.equals("playing")) {
            resumed = true;
            if (part == 2) secondPart = true;
        } else if (ticket == 1 && state.equals("ended")) {
            if (!resumed || !secondPart) {
                Log.e(TAG, "FAIL missed resume or second sentence");
                return;
            }
            main.post(() -> send(2, "start"));
        } else if (ticket == 2 && state.equals("playing")) {
            main.post(
                    () -> {
                        send(1, "stop");
                        send(2, "stop");
                    });
        } else if (ticket == 2 && state.equals("stopped")) {
            main.postDelayed(
                    () -> {
                        try {
                            player.previewClip(5, this::reference);
                        } catch (Exception e) {
                            throw new AssertionError(e);
                        }
                    },
                    400);
        } else if (ticket == 5 && state.equals("ended")) {
            Log.i(TAG, "PASS preview only the five-second PCM window");
            main.postDelayed(
                    () -> {
                        try {
                            enrollment.start(7, this::reference);
                        } catch (Exception e) {
                            throw new AssertionError(e);
                        }
                    },
                    400);
        } else if (ticket == 3 && state.equals("ended")) {
            try {
                profiles.accept(7);
                if (!profiles.available()) throw new AssertionError("Missing saved profile");
                main.post(() -> send(4, "start"));
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        } else if (ticket == 4 && state.equals("ended")) {
            try {
                profiles.delete();
                if (profiles.available()) throw new AssertionError("Profile retained");
                Log.i(TAG, "PASS private profile encode, audition, save, replay and delete");
            } catch (Exception e) {
                throw new AssertionError(e);
            }
            main.postDelayed(
                    () -> {
                        GateSession.lock();
                        try {
                            player.control(
                                    new JSONObject().put("ticket", 3).put("command", "start"));
                            Log.e(TAG, "FAIL locked request accepted");
                        } catch (SecurityException expected) {
                            Log.i(
                                    TAG,
                                    "PASS offline Android AudioTrack, pause, speed, resume, drain,"
                                            + " cancel, lock");
                        } catch (Exception invalid) {
                            Log.e(TAG, "FAIL wrong rejection");
                        }
                    },
                    500);
        }
    }

    // Exercise the existing-recording path with a synthetic stock-voice reference.
    private byte[] reference() throws Exception {
        File bundle = PokkaAssets.prepare(this, () -> false);
        Process child = PokkaAssets.start(this, bundle, "");
        try {
            try (OutputStream in = child.getOutputStream()) {
                in.write(
                        "{\"language\":\"ru\",\"voice\":\"f\",\"chunks\":[\"Сегодня в городе солнечно и тепло.\"]}"
                                .getBytes(StandardCharsets.UTF_8));
            }
            ByteArrayOutputStream audio = new ByteArrayOutputStream();
            SpeechFrames.read(child.getInputStream(), 1, (index, pcm, n) -> audio.write(pcm, 0, n));
            if (child.waitFor() != 0 || audio.size() < 24000) throw new AssertionError();
            byte[] source = audio.toByteArray(), result = new byte[160000];
            for (int i = 0; i < 80000; i++) {
                int off = ((i * 3 / 2) * 2) % source.length;
                result[i * 2] = source[off];
                result[i * 2 + 1] = source[off + 1];
            }
            return result;
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }

    @Override
    public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        if (recording != null) recording.close();
        if (player != null) player.close();
        if (enrollment != null) enrollment.close();
        super.onDestroy();
    }
}
