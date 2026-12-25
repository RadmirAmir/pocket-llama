package dev.pocketllama.voice;

import java.io.EOFException;
import java.util.Arrays;
import java.util.List;

/**
 * Feed every persisted VAD span to accept() in order, then call finish(). One pending pair of
 * sample offsets gives us the midpoint of the next silence. No audio is queued. As before, a failed
 * attempt restarts with a fresh instance and the same regions.
 *
 * <p>Checkpoint n always owns the same 12 s core of its stored region. Context and inference
 * grouping are independent of that numbering. A word crossing a split belongs to exactly one
 * interval by its midpoint. At the outside edges a region may also claim nearby context in the
 * silence, never beyond the midpoint to the next region.
 */
public final class Transcription {
    private static final int SAMPLES_PER_MS = 16;
    private static final int CORE = 12000 * SAMPLES_PER_MS;
    private static final int TAIL = 3000 * SAMPLES_PER_MS;
    private static final int EDGE = 320 * SAMPLES_PER_MS;
    private static final int INTERNAL = 640 * SAMPLES_PER_MS;
    // A joined tail ends at a region edge. A regular core can have two internal edges.
    private static final int MAX_WINDOW = CORE + TAIL + INTERNAL + EDGE;

    public interface Audio {
        /** Write up to count samples at offset zero. Do not retain the borrowed buffer. */
        int readInto(long startSample, float[] buffer, int count) throws Exception;
    }

    public interface Checkpoints {
        boolean contains(int part) throws Exception;

        /** Save the completion marker and words with midpoints in [startMs, endMs) together. */
        void commit(int part, List<SpeechRecognizer.Word> words, long startMs, long endMs)
                throws Exception;
    }

    public interface Guard {
        void check() throws Exception;
    }

    public interface Progress {
        void update(long endSample, long totalSamples) throws Exception;
    }

    private final long totalSamples;
    private final Audio audio;
    private final SpeechRecognizer recognizer;
    private final Checkpoints checkpoints;
    private final Guard guard;
    private final Progress progress;
    private int nextPart;
    private long previousEnd = -1, start = -1, end;
    private float[] buffer;
    private boolean finished;

    /** Resources remain owned by the caller. */
    public Transcription(
            long totalSamples,
            Audio audio,
            SpeechRecognizer recognizer,
            Checkpoints checkpoints,
            Guard guard,
            Progress progress) {
        if (totalSamples < 0) throw new IllegalArgumentException("Negative audio length");
        this.totalSamples = totalSamples;
        this.audio = audio;
        this.recognizer = recognizer;
        this.checkpoints = checkpoints;
        this.guard = guard;
        this.progress = progress;
    }

    public void accept(long from, long to) throws Exception {
        if (finished) throw new IllegalStateException("Transcription complete");
        if (from < 0 || to < from || to > totalSamples)
            throw new IllegalArgumentException("Speech region outside the recording");
        if (from == to) return;
        if (from < end) throw new IllegalArgumentException("Overlapping speech regions");
        if (start >= 0) {
            process(from);
            previousEnd = end;
        }
        start = from;
        end = to;
    }

    public void finish() throws Exception {
        if (finished) throw new IllegalStateException("Transcription complete");
        finished = true;
        try {
            if (start >= 0) process(-1);
        } finally {
            buffer = null;
        }
    }

    private void process(long nextStart) throws Exception {
        long earliest = previousEnd < 0 ? 0 : previousEnd + (start - previousEnd) / 2;
        long latest = nextStart < 0 ? totalSamples : end + (nextStart - end) / 2;
        for (long first = start; first < end; ) {
            // Avoid recognizing the last syllable or short phrase in isolation. Grouping
            // depends on the region alone, so retrying only the tail uses the same signal.
            long last = end - first <= CORE + TAIL ? end : first + CORE;
            long left = Math.max(0, first - (first == start ? EDGE : INTERNAL));
            long right = last + Math.min(totalSamples - last, last == end ? EDGE : INTERNAL);
            List<SpeechRecognizer.Word> words = null;
            for (long core = first; core < last; ) {
                guard.check();
                long stop = core + Math.min(CORE, last - core);
                if (!checkpoints.contains(nextPart)) {
                    if (words == null) words = decode(left, right);
                    guard.check();
                    long lower = core == start ? Math.max(earliest, left) : core;
                    long upper = stop == end ? Math.min(latest, right) : stop;
                    checkpoints.commit(
                            nextPart, words, lower / SAMPLES_PER_MS, upper / SAMPLES_PER_MS);
                }
                nextPart++;
                progress.update(stop, totalSamples);
                core = stop;
            }
            first = last;
        }
    }

    private List<SpeechRecognizer.Word> decode(long left, long right) throws Exception {
        int count = Math.toIntExact(right - left);
        if (buffer == null) buffer = new float[(int) Math.min(totalSamples, MAX_WINDOW)];
        try {
            if (audio.readInto(left, buffer, count) != count) throw new EOFException();
            guard.check();
            return recognizer.recognize(buffer, count, left / SAMPLES_PER_MS);
        } finally {
            Arrays.fill(buffer, 0, count, 0f);
        }
    }
}
