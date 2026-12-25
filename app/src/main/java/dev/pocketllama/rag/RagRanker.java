package dev.pocketllama.rag;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;

/**
 * One exact search. Combine cosine and FTS5 scores, then diversify only with hits actually shown.
 * The cursor hands us one immutable BLOB per row. Only the top candidates survive the scan.
 */
final class RagRanker {
    static final int WINDOW = 40;
    private static final int BYTES = Float.BYTES * RagText.DIMENSIONS;
    private static final int PER_SOURCE = 3;
    private static final double MIN_COSINE = 0.36;
    // A matching term can settle a close call. It must not promote a differently
    // worded passage above a much stronger cross-language match. FTS5 returns
    // negative BM25 values, with tiny magnitudes for common words.
    private static final double MAX_KEYWORD_BOOST = 0.06;
    private static final double BM25_HALF_WEIGHT = 3.0;
    private final float[] query;
    private final float[] scratch = new float[RagText.DIMENSIONS];
    private final PriorityQueue<Hit> dense =
            new PriorityQueue<>(
                    Comparator.comparingDouble((Hit h) -> h.cosine)
                            .thenComparing((a, b) -> Long.compare(b.id, a.id)));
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
            rank = Math.max(0, cosine - MIN_COSINE);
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
        if (dense.size() == WINDOW) {
            Hit last = dense.element();
            if (cosine < last.cosine || (cosine == last.cosine && id >= last.id)) return;
            dense.remove();
        }
        dense.add(new Hit(id, source, cosine, bytes));
    }

    void finishSemantic() {
        for (Hit h : dense) {
            candidates.put(h.id, h);
            maximum = Math.max(maximum, h.rank);
        }
        dense.clear();
    }

    void keyword(long id, String source, byte[] bytes, double bm25) {
        if (!Double.isFinite(bm25) || bm25 > 0)
            throw new IllegalStateException("Invalid FTS5 score");
        if (++lexical > WINDOW) throw new IllegalStateException("Too many keyword results");
        Hit hit = candidates.get(id);
        if (hit == null) {
            hit = new Hit(id, source, score(bytes), bytes);
            candidates.put(id, hit);
        }
        double weight = -bm25;
        hit.rank += MAX_KEYWORD_BOOST * (weight / (BM25_HALF_WEIGHT + weight));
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
