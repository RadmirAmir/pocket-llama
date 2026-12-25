package dev.pocketllama.rag;

import java.nio.*;
import java.util.*;

/** Pre-extraction algorithm from RagStore with an in-memory corpus in place of SQL cursors. */
public final class RagProbe {

    private static final class Hit {
        final long id;
        final String source;
        double cosine, rank;
        float[] vector;

        Hit(long id, String source, double cosine) {
            this.id = id;
            this.source = source;
            this.cosine = cosine;
        }
    }

    private static float[] vector(byte[] bytes) {
        if (bytes.length != RagText.DIMENSIONS * 4)
            throw new IllegalStateException("Invalid index vector");
        float[] vector = new float[RagText.DIMENSIONS];
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(vector);
        return vector;
    }

    public static long rank(float[] queryVector, byte[][] raw, String[] source) {
        PriorityQueue<Hit> dense = new PriorityQueue<>(Comparator.comparingDouble(h -> h.cosine));
        for (int i = 0; i < raw.length; i++) {
            double cosine = RagText.cosine(queryVector, vector(raw[i]));
            if (cosine < 0.36) continue;
            Hit hit = new Hit(i, source[i], cosine);
            dense.add(hit);
            if (dense.size() > 40) dense.poll();
        }
        List<Hit> semantic = new ArrayList<>(dense);
        semantic.sort((a, b) -> Double.compare(b.cosine, a.cosine));
        Map<Long, Hit> candidates = new HashMap<>();
        for (int i = 0; i < semantic.size(); i++) {
            Hit h = semantic.get(i);
            h.rank = 1.0 / (60 + i + 1);
            candidates.put(h.id, h);
        }
        for (int i = 0; i < 40; i++) {
            long id = i;
            Hit h = candidates.get(id);
            if (h == null) {
                h = new Hit(id, source[i], RagText.cosine(queryVector, vector(raw[i])));
                candidates.put(id, h);
            }
            h.rank += 1.15 / (60 + i + 1);
        }
        List<Hit> pool = new ArrayList<>(candidates.values()), selected = new ArrayList<>();
        Map<String, Integer> counts = new HashMap<>();
        double max = 0;
        for (Hit h : pool) max = Math.max(max, h.rank);
        long token = 0;
        while (!pool.isEmpty() && selected.size() < 8) {
            Hit best = null;
            double bestScore = -Double.MAX_VALUE;
            for (Hit h : pool) {
                if (counts.getOrDefault(h.source, 0) >= 3) continue;
                if (h.vector == null) h.vector = vector(raw[(int) h.id]);
                double similarity = 0;
                for (Hit old : selected)
                    similarity = Math.max(similarity, RagText.cosine(h.vector, old.vector));
                double score = 0.8 * h.rank / Math.max(max, 1e-9) - 0.2 * similarity;
                if (score > bestScore || (score == bestScore && best != null && h.id < best.id)) {
                    best = h;
                    bestScore = score;
                }
            }
            if (best == null) break;
            pool.remove(best);
            selected.add(best);
            counts.put(best.source, counts.getOrDefault(best.source, 0) + 1);
            token = token * 31 + best.id;
        }
        return token;
    }
}
