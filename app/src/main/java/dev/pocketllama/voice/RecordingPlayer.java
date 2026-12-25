package dev.pocketllama.voice;

import android.content.Context;
import android.media.MediaPlayer;

import dev.pocketllama.I18n;
import dev.pocketllama.audio.SpeechFocus;
import dev.pocketllama.security.AudioSource;
import dev.pocketllama.security.GateSession;

import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.Executor;

/**
 * Main-thread owner of the recorder's virtual WAV and MediaPlayer. File indexing and Keystore calls
 * run on the I/O executor. Every asynchronous callback belongs to one open attempt.
 */
final class RecordingPlayer implements AutoCloseable {
    interface Listener {
        boolean visible();

        void changed();

        void ended(String id);

        void failed(Exception error);
    }

    interface Recordings {
        AudioSource open(String recording) throws Exception;
    }

    private final Recordings recordings;
    private final SpeechFocus focus;
    private final Executor io, main;
    private final Listener listener;
    private AudioSource source;
    private MediaPlayer player;
    private String id = "";
    private boolean ready, playing;
    private int duration;
    private float speed = 1, applied = 1;
    private long generation;

    RecordingPlayer(Context context, Executor io, Recordings recordings, Listener listener) {
        this.recordings = recordings;
        focus = new SpeechFocus(context, this::pause, this::pause);
        this.io = io;
        main = context.getMainExecutor();
        this.listener = listener;
    }

    boolean appendStatus(JSONObject data) {
        if (!ready) return false;
        try {
            data.put("playerId", id);
            data.put("position", player.getCurrentPosition());
            data.put("duration", duration);
            data.put("playing", playing);
            return playing;
        } catch (Exception e) {
            fail();
            return false;
        }
    }

    void toggle(String recording, JSONObject args) throws IOException {
        GateSession.requireOpen();
        if (ready && id.equals(recording) && !args.has("position")) {
            if (playing) pause();
            else start();
        } else playAt(recording, args.optLong("position"));
    }

    private void requestFocus() throws IOException {
        if (VoiceState.recording) throw new IOException(I18n.t("Сначала завершите запись"));
        if (!listener.visible() || !focus.acquire())
            throw new IOException(I18n.t("Звук занят другим приложением"));
    }

    private void start() throws IOException {
        requestFocus();
        try {
            applySpeed();
            if (!playing) player.start();
            playing = true;
            listener.changed();
        } catch (RuntimeException failure) {
            close();
            throw failure;
        }
    }

    private void applySpeed() {
        if (applied == speed) return;
        player.setPlaybackParams(player.getPlaybackParams().setSpeed(speed));
        applied = speed;
    }

    void seek(String recording, long position) throws IOException {
        GateSession.requireOpen();
        if (ready && id.equals(recording)) seek(position);
        else playAt(recording, position);
    }

    private void seek(long position) {
        long target = Math.max(0L, Math.min(position, duration));
        player.seekTo(target, MediaPlayer.SEEK_CLOSEST);
    }

    void speed(double value) {
        GateSession.requireOpen();
        speed = Double.isFinite(value) ? (float) Math.max(0.75, Math.min(2, value)) : 1f;
        // Android treats nonzero playback speed as start(). Remember changes
        // during pause and apply them only after an explicit play with focus.
        if (!ready || !playing) return;
        try {
            applySpeed();
        } catch (RuntimeException failure) {
            fail();
            return;
        }
        listener.changed();
    }

    private void playAt(String recording, long position) throws IOException {
        if (VoiceState.recording) throw new IOException(I18n.t("Сначала завершите запись"));
        if (ready && id.equals(recording)) {
            seek(position);
            start();
            return;
        }
        close();
        requestFocus();
        id = recording;
        long ticket = generation, epoch = GateSession.epoch();
        io.execute(
                () -> {
                    try {
                        GateSession.requireOpen(epoch);
                        AudioSource audio = recordings.open(recording);
                        main.execute(
                                () -> {
                                    if (ticket != generation
                                            || !GateSession.accepts(epoch)
                                            || !listener.visible()
                                            || VoiceState.recording) {
                                        release(audio);
                                        if (ticket == generation) close();
                                        return;
                                    }
                                    prepare(audio, position);
                                });
                    } catch (Exception e) {
                        main.execute(
                                () -> {
                                    if (generation != ticket) return;
                                    if (listener.visible() && GateSession.accepts(epoch)) fail();
                                    else close();
                                });
                    }
                });
    }

    private void prepare(AudioSource audio, long position) {
        source = audio;
        try {
            MediaPlayer current = new MediaPlayer();
            player = current;
            applied = 1;
            current.setAudioAttributes(SpeechFocus.ATTRIBUTES);
            current.setDataSource(audio);
            current.setOnPreparedListener(
                    m -> {
                        if (player != m) return;
                        if (!listener.visible() || !GateSession.isOpen() || VoiceState.recording) {
                            close();
                            return;
                        }
                        try {
                            duration = m.getDuration();
                            ready = true;
                            seek(position);
                            applySpeed();
                            m.start();
                            playing = true;
                            listener.changed();
                        } catch (RuntimeException e) {
                            fail();
                        }
                    });
            current.setOnSeekCompleteListener(
                    m -> {
                        if (player == m) listener.changed();
                    });
            current.setOnCompletionListener(
                    m -> {
                        if (player == m) {
                            playing = false;
                            focus.close();
                            listener.ended(id);
                            listener.changed();
                        }
                    });
            current.setOnErrorListener(
                    (m, what, extra) -> {
                        if (player == m) fail();
                        return true;
                    });
            current.prepareAsync();
        } catch (Exception e) {
            fail();
        }
    }

    private void fail() {
        close();
        listener.failed(new IOException(I18n.t("Не удалось воспроизвести запись")));
        listener.changed();
    }

    void pause() {
        if (!ready) {
            close();
            return;
        }
        try {
            if (playing) player.pause();
            playing = false;
        } catch (IllegalStateException ignored) {
            close();
        } finally {
            focus.close();
        }
        listener.changed();
    }

    void remove(String recording) {
        if (id.equals(recording)) close();
    }

    private static void release(AudioSource audio) {
        if (audio != null)
            try {
                audio.close();
            } catch (IOException ignored) {
            }
    }

    @Override
    public void close() {
        generation++;
        MediaPlayer current = player;
        player = null;
        ready = false;
        playing = false;
        duration = 0;
        id = "";
        try {
            if (current != null) current.release();
        } finally {
            release(source);
            source = null;
            focus.close();
        }
    }
}
