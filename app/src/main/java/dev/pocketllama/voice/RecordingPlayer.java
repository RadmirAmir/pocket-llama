package dev.pocketllama.voice;

import android.content.Context;
import android.media.MediaPlayer;

import dev.pocketllama.I18n;
import dev.pocketllama.security.AudioSource;
import dev.pocketllama.security.GateSession;
import dev.pocketllama.security.Vault;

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

    private final Context context;
    private final Executor io, main;
    private final Listener listener;
    private AudioSource source;
    private MediaPlayer player;
    private String id = "";
    private boolean ready;
    private float speed = 1;
    private long generation;

    RecordingPlayer(Context context, Executor io, Listener listener) {
        this.context = context.getApplicationContext();
        this.io = io;
        main = context.getMainExecutor();
        this.listener = listener;
    }

    boolean appendStatus(JSONObject data) {
        if (!ready) return false;
        try {
            boolean playing = player.isPlaying();
            data.put("playerId", id);
            data.put("position", player.getCurrentPosition());
            data.put("duration", player.getDuration());
            data.put("playing", playing);
            return playing;
        } catch (Exception e) {
            fail();
            return false;
        }
    }

    void toggle(String recording, JSONObject args) throws IOException {
        if (ready && id.equals(recording) && !args.has("position")) {
            if (player.isPlaying()) player.pause();
            else player.start();
            listener.changed();
        } else playAt(recording, args.optLong("position"));
    }

    void seek(String recording, long position) throws IOException {
        if (ready && id.equals(recording)) seek(position);
        else playAt(recording, position);
    }

    private void seek(long position) {
        long target = Math.max(0L, Math.min(position, player.getDuration()));
        player.seekTo(target, MediaPlayer.SEEK_CLOSEST);
    }

    void speed(double value) {
        speed = (float) Math.max(0.75, Math.min(2, value));
        if (!ready) return;
        boolean playing = player.isPlaying();
        player.setPlaybackParams(player.getPlaybackParams().setSpeed(speed));
        if (!playing) player.pause();
        listener.changed();
    }

    private void playAt(String recording, long position) throws IOException {
        if (VoiceState.recording) throw new IOException(I18n.t("Сначала завершите запись"));
        if (ready && id.equals(recording)) {
            seek(position);
            player.start();
            listener.changed();
            return;
        }
        close();
        id = recording;
        long ticket = generation, epoch = GateSession.epoch();
        io.execute(
                () -> {
                    try {
                        GateSession.requireOpen(epoch);
                        AudioSource audio =
                                new AudioSource(
                                        new PcmFile(
                                                VoiceStore.audio(context, recording),
                                                false,
                                                Vault.key(context)));
                        main.execute(
                                () -> {
                                    if (ticket != generation
                                            || !GateSession.accepts(epoch)
                                            || !listener.visible()
                                            || VoiceState.recording) {
                                        release(audio);
                                        return;
                                    }
                                    prepare(audio, position);
                                });
                    } catch (Exception e) {
                        main.execute(
                                () -> {
                                    if (generation == ticket
                                            && listener.visible()
                                            && GateSession.accepts(epoch)) fail();
                                });
                    }
                });
    }

    private void prepare(AudioSource audio, long position) {
        source = audio;
        try {
            MediaPlayer current = new MediaPlayer();
            player = current;
            current.setDataSource(audio);
            current.setOnPreparedListener(
                    m -> {
                        if (player != m) return;
                        if (!listener.visible() || !GateSession.isOpen() || VoiceState.recording) {
                            close();
                            return;
                        }
                        try {
                            ready = true;
                            seek(position);
                            m.setPlaybackParams(m.getPlaybackParams().setSpeed(speed));
                            m.start();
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
            if (player.isPlaying()) player.pause();
        } catch (IllegalStateException ignored) {
            close();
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
        id = "";
        try {
            if (current != null) current.release();
        } finally {
            release(source);
            source = null;
        }
    }
}
