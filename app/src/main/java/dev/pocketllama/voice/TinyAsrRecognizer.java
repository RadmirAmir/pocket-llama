package dev.pocketllama.voice;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** One CLI per recording. Each request is an independent Transcription window, never a file path. */
final class TinyAsrRecognizer implements SpeechRecognizer {
    static final String EXECUTABLE = "libtinyasr_cli.so";
    private static final int RATE = 16000;
    private static final String INVALID = "Некорректный ответ TinyASR";
    private final ProcessBuilder command;
    private final long timeoutMs;
    private final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1);
    private final byte[] pcm = new byte[16384];
    private final byte[] reply = new byte[256 * 1024];
    private volatile boolean cancelled;
    private volatile Process child;
    private DataOutputStream input;
    private InputStream output;
    private boolean closed;

    TinyAsrRecognizer(File executable, File model, File vad, String language) {
        this(new ProcessBuilder(executable.getAbsolutePath(),
                        "--model", model.getAbsolutePath(), "--vad", vad.getAbsolutePath(),
                        "--lang", language, "--threads", "2", "--beam", "4"),
                90000);
    }

    TinyAsrRecognizer(ProcessBuilder command, long timeoutMs) {
        // Never expose diagnostics, private paths or recognized speech in a failed job's detail.
        this.command = command.redirectError(new File(File.separatorChar == '\\' ? "NUL" : "/dev/null"));
        this.timeoutMs = timeoutMs;
        timer.setRemoveOnCancelPolicy(true);
    }

    private void check() throws InterruptedException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedException();
    }

    private void start() throws Exception {
        try {
            child = command.start();
            check();
            input = new DataOutputStream(child.getOutputStream());
            output = new BufferedInputStream(child.getInputStream());
            if (!"READY".equals(line(32))) throw new IOException();
        } catch (IOException e) {
            throw new IOException("Не удалось запустить TinyASR");
        }
    }

    @Override
    public List<Word> recognize(float[] data, long offsetMs) throws Exception {
        return recognize(data, data.length, offsetMs);
    }

    @Override
    public List<Word> recognize(float[] data, int samples, long offsetMs) throws Exception {
        if (closed) throw new IllegalStateException("TinyASR closed");
        if (samples < 0 || samples > data.length || samples > RATE * 30 || offsetMs < 0)
            throw new IllegalArgumentException("PCM window");
        check();
        if (samples == 0) return Collections.emptyList();
        AtomicBoolean running = new AtomicBoolean(true);
        ScheduledFuture<?> deadline = timer.schedule(() -> {
            if (running.compareAndSet(true, false)) stop();
        }, timeoutMs, TimeUnit.MILLISECONDS);
        try {
            // Start lazily, after SpeechService has published activeAsr for cancellation.
            if (child == null) start();
            check();
            input.writeInt(Integer.reverseBytes(samples));
            for (int first = 0; first < samples; ) {
                check();
                int n = Math.min(pcm.length / 2, samples - first);
                for (int i = 0; i < n; i++) {
                    float v = data[first + i];
                    if (!Float.isFinite(v)) throw new IOException(INVALID);
                    int s = Math.max(-32768, Math.min(32767, Math.round(v * 32768f)));
                    pcm[i * 2] = (byte) s;
                    pcm[i * 2 + 1] = (byte) (s >> 8);
                }
                input.write(pcm, 0, n * 2);
                first += n;
            }
            input.flush();
            String result = line(reply.length);
            check();
            return words(result, samples, offsetMs);
        } finally {
            boolean completed = running.compareAndSet(true, false);
            deadline.cancel(false);
            Arrays.fill(pcm, (byte) 0);
            check();
            if (!completed) throw new IOException("TinyASR не ответил вовремя");
        }
    }

    private String line(int limit) throws IOException {
        int count = 0;
        try {
            while (count < limit) {
                int next = output.read();
                if (next == -1) throw new EOFException(INVALID);
                if (next == '\n')
                    return StandardCharsets.UTF_8.newDecoder()
                            .decode(ByteBuffer.wrap(reply, 0, count)).toString();
                reply[count++] = (byte) next;
            }
            throw new IOException(INVALID);
        } finally {
            Arrays.fill(reply, 0, count, (byte) 0);
        }
    }

    static List<Word> words(String raw, int samples, long offsetMs) throws IOException {
        try {
            JSONTokener tokens = new JSONTokener(raw);
            JSONArray response = new JSONArray(tokens);
            if (tokens.nextClean() != 0 || response.length() > 4096) throw new IOException(INVALID);
            long limit = (samples + 15L) / 16;
            List<Word> result = new ArrayList<>(response.length());
            long previous = 0;
            for (int i = 0; i < response.length(); i++) {
                JSONObject word = response.getJSONObject(i);
                if (!(word.opt("text") instanceof String)
                        || !(word.opt("start") instanceof Number)
                        || !(word.opt("end") instanceof Number)
                        || word.has("join") && !(word.opt("join") instanceof Boolean))
                    throw new IOException(INVALID);
                String text = word.getString("text").trim();
                double start = word.getDouble("start"), end = word.getDouble("end");
                if (text.isEmpty() || text.length() > 4096 || !Double.isFinite(start)
                        || !Double.isFinite(end) || start < 0 || end < start
                        || end > limit / 1000.0 + 1) throw new IOException(INVALID);
                // Clip sub-frame padding and allow a one-millisecond interval for punctuation.
                long from = Math.min(limit - 1, Math.round(start * 1000));
                long to = Math.max(from + 1, Math.min(limit, Math.round(end * 1000)));
                if (from < previous) throw new IOException(INVALID);
                previous = from;
                result.add(new Word(text, offsetMs + from, offsetMs + to, word.optBoolean("join")));
            }
            return result;
        } catch (JSONException invalid) {
            throw new IOException(INVALID);
        }
    }

    private void stop() {
        Process process = child;
        if (process != null && process.isAlive()) process.destroyForcibly();
    }

    @Override
    public void cancel() {
        cancelled = true;
        try {
            timer.execute(this::stop);
        } catch (RejectedExecutionException closed) {
            // The owner closed the process concurrently.
        }
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        try {
            if (child != null) {
                if (cancelled) stop();
                closeStream(input);
                if (!child.waitFor(500, TimeUnit.MILLISECONDS)) stop();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            stop();
            closeStream(output);
            if (child != null) closeStream(child.getErrorStream());
            timer.shutdownNow();
            Arrays.fill(reply, (byte) 0);
            Arrays.fill(pcm, (byte) 0);
        }
    }

    private static void closeStream(Closeable stream) {
        if (stream == null) return;
        try {
            stream.close();
        } catch (IOException ignored) {
        }
    }
}
