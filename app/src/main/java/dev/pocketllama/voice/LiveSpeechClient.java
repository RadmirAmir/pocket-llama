package dev.pocketllama.voice;

import android.content.*;
import android.os.*;

import java.util.*;
import java.util.concurrent.*;

/** Nonblocking recorder side of a private, ordered, single-in-flight Binder stream. */
final class LiveSpeechClient implements ServiceConnection {
    // First ACK includes asset installation and opening all ONNX sessions. Allow up to
    // 40.96 s (1.25 MiB of PCM), then shrink to 11.52 s once the worker catches up.
    private static final int COLD_LIMIT = 128, LIMIT = 36;
    private final Context context;
    private final CountDownLatch ended = new CountDownLatch(1);
    private final ArrayDeque<short[]> queue = new ArrayDeque<>();
    private final short[] partial = new short[LiveTranscript.PACKET];
    private final Messenger replies = new Messenger(new Handler(Looper.getMainLooper(), this::ack));
    private Messenger worker;
    private boolean busy, ending, closed, lastSent;
    private long completed = -1;
    private int used, sequence, limit = COLD_LIMIT;

    private LiveSpeechClient(Context c) {
        context = c;
    }

    static LiveSpeechClient start(Context c, String id, VoiceStore store) {
        try {
            org.json.JSONObject job = store.recognitionJob(id);
            if (job.optInt("expected") != 0
                    || job.optInt("diarize") == 0
                    || job.optInt("asr_done") != 0
                    || !SpeakerDiarization.NEMOTRON.equals(job.optString("diarization_engine")))
                return null;
            LiveSpeechClient client = new LiveSpeechClient(c);
            Intent intent = new Intent(c, LiveSpeechService.class).setAction(id);
            new Thread(() -> client.run(intent), "live-speech-ipc").start();
            return client;
        } catch (Exception | LinkageError | OutOfMemoryError ignored) {
            return null;
        }
    }

    synchronized void offer(short[] block, int n) {
        if (closed || ending) return;
        try {
            int at = 0;
            while (at < n) {
                int take = Math.min(partial.length - used, n - at);
                System.arraycopy(block, at, partial, used, take);
                at += take;
                used += take;
                if (used == partial.length) {
                    if (queue.size() >= limit) {
                        close();
                        return;
                    }
                    queue.add(partial.clone());
                    used = 0;
                    notifyAll();
                }
            }
        } catch (RuntimeException | OutOfMemoryError failure) {
            close();
        }
    }

    // Never hold the recorder's queue monitor over IPC, even for a one-way Binder send.
    private void run(Intent intent) {
        boolean bound = false;
        try {
            bound = context.bindService(intent, this, Context.BIND_AUTO_CREATE);
            if (!bound) return;
            while (true) {
                short[] data;
                Messenger target;
                synchronized (this) {
                    while (!closed && (busy || worker == null || queue.isEmpty())) wait();
                    if (closed) return;
                    data = queue.remove();
                    target = worker;
                    lastSent = ending && queue.isEmpty();
                    busy = true;
                    sequence++;
                }
                try {
                    Message msg = Message.obtain(
                            null, lastSent ? LiveSpeechService.END : LiveSpeechService.PCM);
                    msg.arg1 = sequence;
                    msg.replyTo = replies;
                    msg.getData().putShortArray("samples", data);
                    target.send(msg);
                } finally {
                    Arrays.fill(data, (short) 0);
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (RemoteException | RuntimeException | LinkageError | OutOfMemoryError ignored) {
            // The durable recording remains available for offline recognition.
        } finally {
            close();
            if (bound) {
                try {
                    context.unbindService(this);
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    private synchronized boolean ack(Message msg) {
        if (closed) return true;
        if (!busy || msg.arg1 != sequence
                || msg.what != (lastSent ? LiveSpeechService.END : LiveSpeechService.PCM)) {
            close();
        } else if (msg.what == LiveSpeechService.END) {
            if (ending && queue.isEmpty()) completed = msg.getData().getLong("total", -1);
            close();
        } else {
            busy = false;
            if (queue.size() <= LIMIT) limit = LIMIT;
            VoiceState.liveText = msg.getData().getString("text", "");
            notifyAll();
        }
        return true;
    }

    // Called only after microphone release and encrypted audio close, never from the UI.
    boolean finish(long saved) {
        try {
            synchronized (this) {
                if (closed || saved < 8000) return false;
                ending = true;
                queue.add(Arrays.copyOf(partial, used));
                notifyAll();
            }
            return ended.await(12, TimeUnit.SECONDS) && saved == completed;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (OutOfMemoryError failure) {
            return false;
        } finally {
            close();
        }
    }

    synchronized void close() {
        if (closed) return;
        closed = true;
        Arrays.fill(partial, (short) 0);
        while (!queue.isEmpty()) Arrays.fill(queue.remove(), (short) 0);
        VoiceState.liveText = "";
        notifyAll();
        ended.countDown();
    }

    @Override
    public synchronized void onServiceConnected(ComponentName name, IBinder binder) {
        if (closed) return;
        worker = new Messenger(binder);
        notifyAll();
    }

    @Override
    public void onServiceDisconnected(ComponentName n) {
        close();
    }

    @Override
    public void onBindingDied(ComponentName n) {
        close();
    }

    @Override
    public void onNullBinding(ComponentName n) {
        close();
    }
}
