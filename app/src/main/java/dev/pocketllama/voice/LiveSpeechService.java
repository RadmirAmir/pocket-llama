package dev.pocketllama.voice;

import android.app.*;
import android.content.Intent;
import android.os.*;

import dev.pocketllama.models.BundledAssets;
import dev.pocketllama.security.Vault;

import org.json.*;

import java.io.*;
import java.util.*;

/** Bound only to the recording foreground service. No permission to open a microphone here. */
public final class LiveSpeechService extends Service {
    static final int PCM = 1, END = 2, ERROR = 3;
    // Distinct actions for distinct recording IDs. Android can reuse the service instance
    // between an old unbind and the next bind, including after an aborted inference.
    private final Map<String, Session> sessions = new HashMap<>();

    @Override
    public IBinder onBind(Intent intent) {
        String id = intent.getAction();
        if (id == null || !id.matches("[a-f0-9-]{36}")) return null;
        Session session = new Session(id);
        sessions.put(id, session);
        return new Messenger(session.handler).getBinder();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        Session session = sessions.remove(intent.getAction());
        if (session != null) session.shutdown();
        return false;
    }

    @Override
    public void onDestroy() {
        for (Session session : sessions.values()) session.shutdown();
        sessions.clear();
        super.onDestroy();
    }

    private final class Session {
        private final ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        private final HandlerThread thread;
        private final Handler handler;
        private ModelLease lease;
        private LiveTranscript transcript;
        private VoiceStore store;
        private final String id;
        private int sequence, index;
        private long nextGuard;
        private volatile boolean cancelled;

        Session(String id) {
            this.id = id;
            thread =
                    new HandlerThread("live-speech", android.os.Process.THREAD_PRIORITY_BACKGROUND);
            thread.start();
            handler = new Handler(thread.getLooper(), this::accept);
        }

        private void guard() throws IOException {
            if (cancelled || Thread.currentThread().isInterrupted())
                throw new IOException("Stopped");
            long now = SystemClock.elapsedRealtime();
            if (now < nextGuard) return;
            getSystemService(ActivityManager.class).getMemoryInfo(memory);
            if (memory.lowMemory
                    || memory.availMem < (transcript == null ? 1536L : 768L) * 1024 * 1024
                    || getSystemService(PowerManager.class).getCurrentThermalStatus()
                            >= PowerManager.THERMAL_STATUS_SEVERE)
                throw new IOException("Insufficient resources");
            nextGuard = now + 250;
        }

        private File assets(String prefix, String directory, boolean vadOnly) throws Exception {
            File dir = new File(getFilesDir(), directory);
            BundledAssets bundle =
                    new BundledAssets(
                            dir,
                            name -> getAssets().open(prefix + "/" + name),
                            this::guard,
                            128L * 1024 * 1024,
                            "Storage");
            JSONArray entries = bundle.manifest().getJSONArray("files");
            int installed = 0;
            for (int i = 0; i < entries.length(); i++) {
                JSONObject entry = entries.getJSONObject(i);
                if (vadOnly && !entry.getString("name").equals("silero.onnx")) continue;
                bundle.install(entry, BundledAssets.Validation.INSTALL_RECEIPT);
                installed++;
            }
            if (installed != (vadOnly ? 1 : (dev.pocketllama.DistributionConfig.isPlay(LiveSpeechService.this) ? 5 : 6)))
                throw new IOException("Incomplete streaming bundle");
            return dir;
        }

        private void open() throws Exception {
            if (!Vault.ready(LiveSpeechService.this)) throw new IOException("Vault unavailable");
            lease = ModelLease.await(getFilesDir(), this::guard);
            boolean play = dev.pocketllama.DistributionConfig.isPlay(LiveSpeechService.this);
            File dir = assets("streaming", play ? "speech-stream-play" : "speech-stream-v1", false);
            File vad = play ? null : assets("speech", "speech-models-v1", true);
            guard();
            transcript = new LiveTranscript(dir, vad);
            store = new VoiceStore(LiveSpeechService.this);
        }

        private boolean accept(Message msg) {
            short[] data = null;
            Message reply = Message.obtain(null, msg.what);
            reply.arg1 = msg.arg1;
            try {
                guard();
                if (msg.arg1 != ++sequence || (msg.what != PCM && msg.what != END))
                    throw new IOException("Out-of-order packet");
                data = msg.getData().getShortArray("samples");
                if (data == null || data.length > LiveTranscript.PACKET)
                    throw new IOException("Bad packet");
                if (transcript == null) open();
                guard();
                List<SpeechRecognizer.Word> words = new ArrayList<>();
                List<Integer> labels = new ArrayList<>();
                String text =
                        transcript.accept(
                                data,
                                msg.what == END,
                                (word, speaker) -> {
                                    words.add(word);
                                    labels.add(speaker);
                                });
                guard();
                if (!words.isEmpty()) {
                    store.stageLiveWords(id, index, words, labels);
                    index += words.size();
                }
                reply.getData().putString("text", text);
                if (msg.what == END) {
                    reply.getData().putLong("total", transcript.samples());
                    release();
                }
            } catch (Exception | LinkageError | OutOfMemoryError failure) {
                reply.what = ERROR;
                release();
            } finally {
                if (data != null) Arrays.fill(data, (short) 0);
            }
            try {
                msg.replyTo.send(reply);
            } catch (RemoteException | RuntimeException unavailable) {
                release();
            }
            return true;
        }

        private void release() {
            cancelled = true;
            try {
                if (transcript != null) transcript.close();
            } catch (Exception ignored) {
            }
            try {
                if (store != null) store.close();
            } catch (Exception ignored) {
            }
            try {
                if (lease != null) lease.close();
            } catch (Exception ignored) {
            }
            transcript = null;
            store = null;
            lease = null;
        }

        void shutdown() {
            cancelled = true;
            handler.post(this::release);
            thread.quitSafely();
        }
    }
}
