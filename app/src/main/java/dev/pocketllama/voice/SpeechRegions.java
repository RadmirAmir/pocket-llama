package dev.pocketllama.voice;

import java.util.ArrayList;
import java.util.List;

/** Convert consecutive Silero scores to the original 16 kHz sample boundaries. */
public final class SpeechRegions {
    private static final int PADDING = 3840, SILENCE = 10400, MIN_SPEECH = 4000;
    private static final int BATCH = 64;

    /**
     * Per-recording level history for Silero. Adjust only the scratch block read during the
     * VAD pass. The recognizer, speaker embeddings and playback read the original PCM.
     * A loud voice can otherwise suppress a much quieter voice in the recurrent detector.
     */
    public static final class VadLevel {
        // At 32 ms per block the two peak envelopes halve in about 0.17 s and 22 s.
        private float recentPeak, referencePeak;

        public void adjust(float[] block, int count) {
            if (count < 1 || count > 512 || count > block.length)
                throw new IllegalArgumentException("Invalid VAD block");
            float peak = 0;
            for (int i = 0; i < count; i++) peak = Math.max(peak, Math.abs(block[i]));
            if (!Float.isFinite(peak)) throw new IllegalArgumentException("Invalid VAD samples");
            recentPeak = Math.max(peak, recentPeak * .88f);
            referencePeak = Math.max(peak, referencePeak * .999f);
            // Keep the original level near either peak. Limit amplification to 24 dB
            // and the boosted peak to 4% of full scale. Silence stays silent.
            float target = Math.min(.04f, .20f * referencePeak);
            if (peak == 0 || recentPeak >= target) return;
            float gain = Math.min(16f, target / recentPeak);
            for (int i = 0; i < count; i++) block[i] *= gain;
        }
    }

    public static final class Span {
        public final long start, end;

        Span(long start, long end) {
            this.start = start;
            this.end = end;
        }
    }

    /** Synchronous, borrowed batch. The receiver commits it before returning. */
    public interface Sink {
        void commit(int first, List<Span> spans) throws Exception;
    }

    private final List<Span> pending = new ArrayList<>(BATCH);
    private final Sink sink;
    private final long total;
    private int committed;
    private long position, rawStart = -1, lastVoice;
    private boolean finished;

    public SpeechRegions(long total, Sink sink) {
        if (total < 0) throw new IllegalArgumentException();
        this.total = total;
        this.sink = sink;
    }

    public void accept(float probability, int count) throws Exception {
        if (finished) throw new IllegalStateException("VAD complete");
        if (!Float.isFinite(probability)
                || probability < 0
                || probability > 1
                || count < 1
                || count > 512
                || count > total - position)
            throw new IllegalArgumentException("Invalid VAD window");
        if (probability >= .5f) {
            if (rawStart < 0) rawStart = position;
            lastVoice = position + count;
        } else if (rawStart >= 0 && probability >= .35) lastVoice = position + count;
        if (rawStart >= 0 && position - lastVoice >= SILENCE) endRegion();
        position += count;
    }

    private void endRegion() throws Exception {
        if (lastVoice - rawStart >= MIN_SPEECH) {
            pending.add(
                    new Span(
                            Math.max(0, rawStart - PADDING), Math.min(total, lastVoice + PADDING)));
            if (pending.size() == BATCH) flush();
        }
        rawStart = -1;
    }

    private void flush() throws Exception {
        if (pending.isEmpty()) return;
        sink.commit(committed, pending);
        committed += pending.size();
        pending.clear();
    }

    public void finish() throws Exception {
        if (finished || position != total) throw new IllegalStateException("Incomplete VAD");
        if (rawStart >= 0) endRegion();
        flush();
        finished = true;
    }
}
