package dev.pocketllama.voice;

import java.util.Arrays;

/**
 * Joins one ASR checkpoint to its speaker intervals. The caller streams rows from a single interval
 * query. Memory depends only on the words in the current checkpoint, never on the duration or
 * speaker count of the recording. Times are absolute milliseconds and intervals are half-open.
 */
public final class WordSpeakers {
    private static final int CHANNELS = 13;
    // ASR keeps a little context just outside a speech region. A boundary word can
    // intersect its CAM++ window even though its midpoint falls a few frames outside.
    private static final int EDGE_MS = 80, NEIGHBOR_MS = 1000;
    private long firstStart = Long.MAX_VALUE, lastEnd = Long.MIN_VALUE;
    private int unanimous; // zero until the first window, negative once ambiguous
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
        if (latest == null && unanimous >= 0) {
            if (speaker <= 0
                    || speaker >= CHANNELS
                    || end <= start
                    || !Double.isFinite(score)
                    || score < 0.55
                    || unanimous != 0 && unanimous != speaker) {
                unanimous = -1;
            } else {
                unanimous = speaker;
                firstStart = Math.min(firstStart, start);
                lastEnd = Math.max(lastEnd, end);
            }
        }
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

    /**
     * Use only for actual words in the current checkpoint. Point queries and Nemotron retain exact
     * half-open semantics. For CAM++ allow an edge touch when every window is confident, including
     * the one covering the adjacent word. Never fill a silence between windows or move a word to a
     * different checkpoint.
     */
    public int forWord(int index, long start, long end) {
        int exact = at(index);
        if (exact != 0 || unanimous <= 0 || end <= start) return exact;
        long time = midpoints[index];
        if (time < start || time >= end) return exact;
        int neighbor;
        if (time < firstStart && firstStart - time <= EDGE_MS && end >= firstStart) {
            neighbor = index + 1;
        } else if (time >= lastEnd && time - lastEnd <= EDGE_MS && start < lastEnd) {
            neighbor = index - 1;
        } else return exact;
        return neighbor >= 0
                        && neighbor < midpoints.length
                        && Math.abs(midpoints[neighbor] - time) <= NEIGHBOR_MS
                        && at(neighbor) == unanimous
                ? unanimous
                : exact;
    }
}
