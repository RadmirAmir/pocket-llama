package dev.pocketllama.voice;

import java.util.List;

/**
 * Runtime-independent speech boundary. Input is mono, 16 kHz PCM; word times are absolute
 * milliseconds in the recording, including offsetMs.
 *
 * <p>The worker owns the recognizer and closes it once. cancel() may be called from another thread;
 * it requests cancellation, not necessarily immediate native interruption. The caller must check
 * cancellation before committing.
 */
public interface SpeechRecognizer extends AutoCloseable {
    List<Word> recognize(float[] pcm, long offsetMs) throws Exception;

    /** Borrow a prefix. Older adapters that require a full-length array receive an exact copy. */
    default List<Word> recognize(float[] pcm, int samples, long offsetMs) throws Exception {
        if (samples < 0 || samples > pcm.length) throw new IllegalArgumentException("PCM size");
        if (samples == pcm.length) return recognize(pcm, offsetMs);
        float[] copy = java.util.Arrays.copyOf(pcm, samples);
        try {
            return recognize(copy, offsetMs);
        } finally {
            java.util.Arrays.fill(copy, 0f);
        }
    }

    void cancel();

    final class Word {
        public final String text;
        public final long startMs;
        public final long endMs;
        public final boolean joinPrevious;

        public Word(String text, long startMs, long endMs) {
            this(text, startMs, endMs, false);
        }

        public Word(String text, long startMs, long endMs, boolean joinPrevious) {
            this.text = text;
            this.startMs = startMs;
            this.endMs = endMs;
            this.joinPrevious = joinPrevious;
        }
    }
}
