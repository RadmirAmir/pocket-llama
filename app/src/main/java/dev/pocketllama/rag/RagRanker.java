package dev.pocketllama.rag;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;

/**
 * One exact search. Fuse semantic and lexical ranks, then diversify only with hits actually shown.
 * The cursor hands us one immutable BLOB per row. Only the top candidates survive the scan.
 */
final class RagRanker {
    static final int WINDOW = 40;
    private static final int BYTES = Float.BYTES * RagText.DIMENSIONS;
    private static final int PER_SOURCE = 3;
    private static final double MIN_COSINE = 0.36;
    private final float[] query;
    private final float[] scratch = new float[RagText.DIMENSIONS];
    private final PriorityQueue<Hit> dense =
            new PriorityQueue<>(Comparator.comparingDouble(h -> h.cosine));
    private final Map<Long, Hit> candidates = new HashMap<>();
    private final Map<String, Integer> counts = new HashMap<>();
    private int lexical;
    private double maximum = 1e-9;

    static final class Hit {
        final long id;
        final String source;
        final double cosine;
        private byte[] raw;
        private float[] vector;
        private double rank, redundancy;

        Hit(long id, String source, double cosine, byte[] raw) {
            this.id = id;
            this.source = source;
            this.cosine = cosine;
            this.raw = raw;
        }

        float[] vector() {
            if (vector == null) {
                vector = decode(raw);
                raw = null;
            }
            return vector;
        }
    }

    RagRanker(float[] query) {
        validate(query);
        this.query = query;
    }

    void semantic(long id, String source, byte[] bytes) {
        double cosine = score(bytes);
        if (cosine < MIN_COSINE) return;
        dense.add(new Hit(id, source, cosine, bytes));
        if (dense.size() > WINDOW) dense.poll();
    }

    void finishSemantic() {
        List<Hit> ranked = new ArrayList<>(dense);
        dense.clear();
        ranked.sort((a, b) -> Double.compare(b.cosine, a.cosine));
        int rank = 0;
        for (Hit h : ranked) {
            h.rank = 1.0 / (60 + ++rank);
            candidates.put(h.id, h);
            maximum = Math.max(maximum, h.rank);
        }
    }

    void keyword(long id, String source, byte[] bytes) {
        if (++lexical > WINDOW) throw new IllegalStateException("Too many keyword results");
        Hit hit = candidates.get(id);
        if (hit == null) {
            hit = new Hit(id, source, score(bytes), bytes);
            candidates.put(id, hit);
        }
        hit.rank += 1.15 / (60 + lexical);
        maximum = Math.max(maximum, hit.rank);
    }

    /** The caller may reject a stale or overlapping passage without changing selection weights. */
    Hit next() {
        Hit best = null;
        double bestScore = -Double.MAX_VALUE;
        for (Hit h : candidates.values()) {
            if (counts.getOrDefault(h.source, 0) >= PER_SOURCE) continue;
            double score = 0.8 * h.rank / maximum - 0.2 * h.redundancy;
            if (score > bestScore || (score == bestScore && best != null && h.id < best.id)) {
                best = h;
                bestScore = score;
            }
        }
        if (best != null) candidates.remove(best.id);
        return best;
    }

    void accept(Hit chosen) {
        counts.put(chosen.source, counts.getOrDefault(chosen.source, 0) + 1);
        for (Hit remaining : candidates.values()) {
            if (counts.getOrDefault(remaining.source, 0) >= PER_SOURCE) continue;
            remaining.redundancy =
                    Math.max(
                            remaining.redundancy,
                            RagText.cosine(remaining.vector(), chosen.vector()));
        }
    }

    private double score(byte[] bytes) {
        unpack(bytes, scratch);
        double score = RagText.cosine(query, scratch);
        if (!Double.isFinite(score)) throw invalidVector();
        return score;
    }

    static float[] decode(byte[] bytes) {
        float[] vector = new float[RagText.DIMENSIONS];
        unpack(bytes, vector);
        validate(vector);
        return vector;
    }

    private static void unpack(byte[] bytes, float[] target) {
        if (bytes.length != BYTES) throw invalidVector();
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(target);
    }

    static byte[] encode(float[] vector) {
        validate(vector);
        ByteBuffer buffer = ByteBuffer.allocate(BYTES).order(ByteOrder.LITTLE_ENDIAN);
        buffer.asFloatBuffer().put(vector);
        return buffer.array();
    }

    private static void validate(float[] vector) {
        if (vector.length != RagText.DIMENSIONS) throw invalidVector();
        for (float value : vector) if (!Float.isFinite(value)) throw invalidVector();
    }

    private static IllegalStateException invalidVector() {
        return new IllegalStateException("Invalid index vector");
    }
}
