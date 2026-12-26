package dev.pocketllama.voice;

import java.io.IOException;
import java.util.Arrays;

/**
 * Bounded mobile adaptation of FASTDIAR's online clustering. Each confident frame votes for the
 * delayed label. Uncertain frames never move a speaker centroid. Retain at most 32 anchors per
 * speaker and a short history for delayed ASR words.
 */
final class FastDiarClusters {
    static final int DIM = 192;
    private static final int DELAY = 12, LOOKBACK = 10, MAX = 12, ANCHORS = 32, HISTORY = 128;
    private final float[][] vectors = new float[DELAY + 1][];
    private final boolean[] speech = new boolean[DELAY + 1];
    private final int[] labels = new int[HISTORY];
    private final Cluster[] speakers = new Cluster[MAX];
    private int count, frames, decided;

    void accept(float[] vector, boolean voiced) throws IOException {
        if (vector.length != DIM) throw new IOException("Invalid speaker vector");
        float norm = normalize(vector);
        if (!Float.isFinite(norm)) throw new IOException("Invalid speaker embedding");
        int slot = frames % vectors.length;
        vectors[slot] = vector;
        speech[slot] = voiced;
        int vote = 0;
        if (voiced
                && frames >= LOOKBACK
                && dot(vector, vectors[(frames - LOOKBACK) % vectors.length]) >= 0.8f) {
            vote = nearest(vector);
            if (count < MAX && (vote == 0 || dot(vector, speakers[vote - 1].center) < 0.4f)) {
                speakers[count++] = new Cluster();
                vote = count;
            }
            if (vote > 0
                    && (speakers[vote - 1].size == 0
                            || dot(vector, speakers[vote - 1].center) >= 0.4f))
                speakers[vote - 1].add(vector);
        }
        frames++;
        if (frames > DELAY) decide(vote);
    }

    private void decide(int vote) {
        int slot = decided % vectors.length;
        int chosen = !speech[slot] ? 0 : vote != 0 ? vote : nearest(vectors[slot]);
        labels[decided % HISTORY] = chosen;
        decided++;
    }

    void finish() {
        while (decided < frames) decide(0);
    }

    long decidedMs() {
        return decided * 80L;
    }

    int at(long ms) {
        int t = Math.min((int) (ms / 80), decided - 1);
        // An RNN-T token may be emitted just after the end of the sound.
        for (int i = t; i >= 0 && i >= decided - HISTORY && i >= t - 5; i--)
            if (labels[i % HISTORY] != 0) return labels[i % HISTORY];
        return 0;
    }

    private int nearest(float[] vector) {
        int result = 0;
        float best = -2;
        for (int i = 0; i < count; i++) {
            float score = dot(vector, speakers[i].center);
            if (score > best) {
                best = score;
                result = i + 1;
            }
        }
        return result;
    }

    private static float dot(float[] x, float[] y) {
        float score = 0;
        for (int i = 0; i < DIM; i++) score += x[i] * y[i];
        return score;
    }

    private static float normalize(float[] vector) {
        float norm = (float) Math.sqrt(dot(vector, vector));
        if (norm > 0) for (int i = 0; i < DIM; i++) vector[i] /= norm;
        return norm;
    }

    private static final class Cluster {
        final float[][] anchors = new float[ANCHORS][];
        final float[] center = new float[DIM], column = new float[ANCHORS];
        int size, next;

        void add(float[] vector) {
            anchors[next] = vector;
            next = (next + 1) % ANCHORS;
            size = Math.min(size + 1, ANCHORS);
            for (int i = 0; i < DIM; i++) {
                for (int j = 0; j < size; j++) column[j] = anchors[j][i];
                Arrays.sort(column, 0, size);
                center[i] = (column[size / 2] + column[(size - 1) / 2]) * 0.5f;
            }
            normalize(center);
        }
    }

    void clear() {
        for (float[] v : vectors) if (v != null) Arrays.fill(v, 0);
        for (int i = 0; i < count; i++) {
            for (float[] v : speakers[i].anchors) if (v != null) Arrays.fill(v, 0);
            Arrays.fill(speakers[i].center, 0);
            Arrays.fill(speakers[i].column, 0);
        }
    }
}
