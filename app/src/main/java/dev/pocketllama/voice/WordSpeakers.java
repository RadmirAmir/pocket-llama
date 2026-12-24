package dev.pocketllama.voice;

import java.util.Arrays;

/**
 * Joins one ASR checkpoint to its speaker intervals. The caller streams rows from a single interval
 * query. Memory depends only on the words in the current checkpoint, never on the duration or
 * speaker count of the recording. Times are absolute milliseconds and intervals are half-open.
 */
public final class WordSpeakers {
    private static final int CHANNELS = 13;
    private final long[] midpoints;
    private final int[] speakers;
    private final long[] latest;
    private final double[] votes;

    public WordSpeakers(long[] midpoints, boolean nemotron) {
        this.midpoints = midpoints;
        speakers = new int[midpoints.length];
        latest = nemotron ? new long[midpoints.length] : null;
        votes = nemotron ? null : new double[CHANNELS * midpoints.length];
        if (nemotron) Arrays.fill(latest, Long.MIN_VALUE);
    }

    public void add(long start, long end, int speaker, double score) {
        if (speaker <= 0 || speaker >= CHANNELS || end <= start) return;
        for (int i = 0; i < midpoints.length; i++) {
            long time = midpoints[i];
            if (time < start || time >= end) continue;
            if (latest != null) {
                // Nemotron allows overlap. Resolve ties like ORDER BY start DESC, speaker ASC.
                if (start > latest[i] || (start == latest[i] && speaker < speakers[i])) {
                    latest[i] = start;
                    speakers[i] = speaker;
                }
            } else {
                double half = (end - start) / 2.0;
                double center = start + half;
                votes[i * CHANNELS + speaker] +=
                        Math.max(0.1, 1 - Math.abs(time - center) / half) * Math.max(0, score);
            }
        }
    }

    public int at(int word) {
        if (latest != null) return speakers[word];
        int base = word * CHANNELS, best = 0;
        for (int i = 1; i < CHANNELS; i++) {
            if (votes[base + i] > votes[base + best]) best = i;
        }
        return best;
    }
}
