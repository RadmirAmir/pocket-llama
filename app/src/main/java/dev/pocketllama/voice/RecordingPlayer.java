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

    private enum State {
        EMPTY,
        CUED,
        OPENING,
        PAUSED,
        PLAYING
    }

    private State state = State.EMPTY;
    private long cursor;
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

    boolean holds(String recording) {
        return state != State.EMPTY && id.equals(recording);
    }

    private boolean prepared() {
        return state == State.PLAYING || state == State.PAUSED;
    }

    boolean appendStatus(JSONObject data) {
        if (state == State.EMPTY) return false;
        try {
            data.put("playerId", id);
            data.put("position", prepared() ? player.getCurrentPosition() : cursor);
            if (prepared()) data.put("duration", duration);
            data.put("playing", state == State.PLAYING);
            data.put("preparing", state == State.OPENING);
            data.put("playbackRate", speed);
            return state == State.PLAYING;
        } catch (Exception e) {
            fail();
            return false;
        }
    }

    void toggle(String recording, JSONObject args) throws IOException {
        GateSession.requireOpen();
        if (holds(recording) && !args.has("position")) {
            switch (state) {
                case OPENING:
                case PLAYING:
                    pause();
                    return;
                case PAUSED:
                    start();
                    return;
                case CUED:
                    playAt(recording, cursor);
                    return;
                default:
                    break;
            }
        }
        playAt(recording, args.optLong("position"));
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
            if (state != State.PLAYING) player.start();
            state = State.PLAYING;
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
        if (!holds(recording)) {
            close();
            id = recording;
            state = State.CUED;
        }
        if (prepared()) seek(position);
        else {
            // Scrubbing without playing must never open a file or take audio
            // focus. A seek during prepare simply changes its start point.
            cursor = Math.max(0, position);
            listener.changed();
        }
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
        if (state != State.PLAYING) return;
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
        if (holds(recording) && prepared()) {
            seek(position);
            start();
            return;
        }
        if (holds(recording) && state == State.OPENING) {
            seek(recording, position);
            return;
        }
        close();
        requestFocus();
        id = recording;
        cursor = Math.max(0, position);
        state = State.OPENING;
        listener.changed();
        long ticket = generation, epoch = GateSession.epoch();
        try {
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
                                            if (ticket == generation) {
                                                close();
                                                listener.changed();
                                            }
                                            return;
                                        }
                                        prepare(audio);
                                    });
                        } catch (Exception e) {
                            main.execute(
                                    () -> {
                                        if (generation != ticket) return;
                                        if (listener.visible() && GateSession.accepts(epoch))
                                            fail();
                                        else close();
                                    });
                        }
                    });
        } catch (RuntimeException e) {
            close();
            listener.changed();
            throw e;
        }
    }

    private void prepare(AudioSource audio) {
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
                            seek(cursor);
                            applySpeed();
                            m.start();
                            state = State.PLAYING;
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
                            state = State.PAUSED;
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
        if (state == State.OPENING) {
            leave(id);
            return;
        }
        if (state != State.PLAYING) return;
        try {
            player.pause();
            state = State.PAUSED;
        } catch (IllegalStateException ignored) {
            close();
        } finally {
            focus.close();
        }
        listener.changed();
    }

    // Leave no invisible audio or open encrypted file behind a different
    // screen. Retain only a cursor for this session, discarded on lock.
    void leave(String recording) {
        if (!holds(recording) || state == State.CUED) return;
        long position = cursor;
        try {
            if (prepared()) position = player.getCurrentPosition();
            if (duration > 0 && position >= duration) position = 0;
        } catch (IllegalStateException ignored) {
            position = 0;
        }
        close();
        id = recording;
        cursor = position;
        state = State.CUED;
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
        state = State.EMPTY;
        cursor = 0;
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
