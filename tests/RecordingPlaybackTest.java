package dev.pocketllama.voice;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import dev.pocketllama.security.AudioSource;
import dev.pocketllama.security.GateSession;

import org.json.JSONObject;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/** The production MediaPlayer opens a silent, disposable v1 recording through the virtual WAV. */
public final class RecordingPlaybackTest implements RecordingPlayer.Listener, AutoCloseable {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Activity activity;
    private final File file;
    private final RecordingPlayer player;
    private final Runnable next;
    private long deadline;
    private int stage, pausedAt;
    private boolean closed;

    public RecordingPlaybackTest(Activity activity, Runnable next) {
        this.activity = activity;
        this.next = next;
        file = new File(activity.getNoBackupFilesDir(), "silent.pka");
        player =
                new RecordingPlayer(
                        activity,
                        io,
                        id -> {
                            SecretKey key = KeyGenerator.getInstance("AES").generateKey();
                            try (PcmFile pcm = new PcmFile(file, true, key)) {
                                short[] silence = new short[16000];
                                for (int seconds = 0; seconds < 12; seconds++)
                                    pcm.append(silence, silence.length);
                            }
                            return new AudioSource(new PcmFile(file, false, key));
                        },
                        this);
    }

    public void start() {
        try {
            deadline = SystemClock.elapsedRealtime() + 25000;
            player.seek("test", 400);
            checkCursor("test", 400, false);
            player.toggle("stale", new JSONObject());
            checkCursor("stale", 0, true);
            player.toggle("stale", new JSONObject());
            checkCursor("stale", 0, false);
            player.seek("test", 300);
            player.toggle("test", new JSONObject());
            player.seek("test", 600);
            checkCursor("test", 600, true);
            player.leave("stale");
            checkCursor("test", 600, true);
            main.postDelayed(this::poll, 100);
        } catch (Exception e) {
            failed(e);
        }
    }

    @Override
    public boolean visible() {
        return !closed && !activity.isDestroyed() && GateSession.isOpen();
    }

    @Override
    public void ended(String id) {
        failed(new Exception("premature completion"));
    }

    @Override
    public void changed() {}

    @Override
    public void failed(Exception e) {
        Log.e(
                "PocketAudioTest",
                "FAIL encrypted playback step "
                        + stage
                        + " "
                        + e.getClass().getSimpleName()
                        + " window="
                        + activity.hasWindowFocus()
                        + " visible="
                        + visible()
                        + " at "
                        + (e.getStackTrace().length > 0 ? e.getStackTrace()[0] : "unknown"));
        close();
    }

    private void checkCursor(String id, long position, boolean preparing) throws Exception {
        JSONObject status = new JSONObject();
        if (player.appendStatus(status)
                || !id.equals(status.getString("playerId"))
                || status.getBoolean("preparing") != preparing
                || status.getLong("position") != position
                || status.has("duration")) throw new Exception("unexpected playback cursor");
    }

    private void poll() {
        if (closed) return;
        try {
            if (SystemClock.elapsedRealtime() > deadline) throw new Exception("timeout");
            JSONObject state = new JSONObject();
            boolean playing = player.appendStatus(state);
            if (state.has("playerId") && !"test".equals(state.getString("playerId")))
                throw new Exception("old player");
            int position = state.optInt("position");
            if (stage == 0 && playing && position > 500) {
                if (Math.abs(state.getInt("duration") - 12000) > 100)
                    throw new Exception("duration");
                player.toggle("test", new JSONObject());
                stage = 1;
            } else if (stage == 1) {
                if (playing) throw new Exception("not paused");
                pausedAt = position;
                player.speed(1.5);
                stage = 2;
            } else if (stage == 2) {
                if (playing || Math.abs(position - pausedAt) > 80)
                    throw new Exception("speed started audio");
                player.seek("test", 4100);
                stage = 3;
            } else if (stage == 3) {
                if (playing) throw new Exception("seek started audio");
                if (position >= 4000) {
                    player.toggle("test", new JSONObject());
                    stage = 4;
                }
            } else if (stage == 4 && playing && position > 4250) {
                player.leave("test");
                JSONObject pending = new JSONObject();
                if (player.appendStatus(pending)
                        || pending.optBoolean("preparing")
                        || pending.has("duration")
                        || pending.optLong("position") < 4200) throw new Exception("leave");
                player.toggle("test", new JSONObject());
                stage = 5;
            } else if (stage == 5 && playing && position > 4250) {
                Log.i(
                        "PocketAudioTest",
                        "PASS cue, cancel while opening, change pending seek, leave, reopen and"
                                + " resume");
                player.pause();
                player.close();
                JSONObject stale = new JSONObject();
                if (player.appendStatus(stale) || stale.has("playerId"))
                    throw new Exception("stale controls");
                GateSession.lock();
                try {
                    player.toggle("test", new JSONObject());
                    throw new Exception("request after lock");
                } catch (SecurityException expected) {
                    GateSession.unlock();
                }
                Log.i(
                        "PocketAudioTest",
                        "PASS encrypted MediaPlayer, stale open, pause, speed, seek, resume and"
                                + " lock");
                close();
                main.post(next);
                return;
            }
            main.postDelayed(this::poll, 180);
        } catch (Exception e) {
            failed(e);
        }
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        main.removeCallbacksAndMessages(null);
        player.close();
        io.execute(() -> file.delete());
        io.shutdown();
    }
}
