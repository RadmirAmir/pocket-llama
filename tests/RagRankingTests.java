package dev.pocketllama.rag;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;

/** Cross-check selection against an independent full sort and recomputed redundancy. */
public final class RagRankingTests {
    private static int checks;

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }

    static final class Row {
        final long id;
        final String source;
        final float[] vector;
        final double similarity;
        double rank;

        Row(int id, String source, float[] vector) {
            this.id = id;
            this.source = source;
            this.vector = vector;
            similarity = vector[0];
        }
    }

    private static Map<Long, Row> reference(List<Row> rows, List<Row> keywords) {
        List<Row> sorted = new ArrayList<>(rows);
        sorted.sort(
                Comparator.comparingDouble((Row r) -> r.similarity)
                        .reversed()
                        .thenComparingLong(r -> r.id));
        Map<Long, Row> hits = new HashMap<>();
        for (Row row : sorted) {
            if (hits.size() >= 40 || row.similarity < .36) break;
            row.rank = row.similarity - .36;
            hits.put(row.id, row);
        }
        for (int i = 0; i < keywords.size(); i++) {
            Row row = keywords.get(i);
            double strength = 40.0 - i;
            row.rank = Math.max(0, row.similarity - .36) + .06 * (strength / (strength + 3));
            hits.put(row.id, row);
        }
        return hits;
    }

    private static Row best(Collection<Row> rows, List<Row> selected, double max) {
        Row result = null;
        double score = -Double.MAX_VALUE;
        for (Row row : rows) {
            double overlap = 0;
            int count = 0;
            for (Row old : selected) {
                if (old.source.equals(row.source)) count++;
                overlap = Math.max(overlap, RagText.cosine(row.vector, old.vector));
            }
            if (count >= 3) continue;
            double value = .8 * row.rank / Math.max(max, 1e-9) - .2 * overlap;
            if (value > score || value == score && result != null && row.id < result.id) {
                score = value;
                result = row;
            }
        }
        return result;
    }

    private static float[] vector(double first, Random rng) {
        float[] v = new float[768];
        v[0] = (float) first;
        v[1 + rng.nextInt(25)] =
                (float) (Math.sqrt(1 - first * first) * (rng.nextBoolean() ? -1 : 1));
        return v;
    }

    static void compare(int seed, int count, boolean ties) {
        Random rng = new Random(seed);
        RagRanker actual = new RagRanker(vector(1, rng));
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Row row =
                    new Row(
                            i + 1,
                            "source-" + rng.nextInt(seed % 13 + 1),
                            vector(ties ? .5 : rng.nextDouble() * 1.4 - .4, rng));
            rows.add(row);
            actual.semantic(row.id, row.source, RagRanker.encode(row.vector));
        }
        actual.finishSemantic();
        List<Row> terms = new ArrayList<>(rows);
        Collections.shuffle(terms, rng);
        terms = terms.subList(0, Math.min(rows.size(), seed % 3 == 0 ? 0 : 40));
        for (int i = 0; i < terms.size(); i++) {
            Row term = terms.get(i);
            actual.keyword(term.id, term.source, RagRanker.encode(term.vector), i - 40.);
        }
        Map<Long, Row> remaining = reference(rows, terms);
        List<Row> selected = new ArrayList<>();
        double max = remaining.values().stream().mapToDouble(r -> r.rank).max().orElse(0);
        while (true) {
            Row expected = best(remaining.values(), selected, max);
            RagRanker.Hit hit = actual.next();
            if (expected == null) {
                check(hit == null, "unexpected extra hit");
                break;
            }
            check(
                    hit != null
                            && hit.id == expected.id
                            && hit.source.equals(expected.source)
                            && hit.cosine == expected.similarity,
                    "rank/order mismatch for seed " + seed);
            remaining.remove(expected.id);
            if (hit.id % 5 == 0) continue; // rejected stale or overlapping source
            selected.add(expected);
            actual.accept(hit);
        }
    }

    private static void invalid(Runnable run) {
        try {
            run.run();
            throw new AssertionError("invalid vector accepted");
        } catch (IllegalStateException expected) {
            checks++;
        }
    }

    private static void fusion(Random r) {
        RagRanker ranker = new RagRanker(vector(1, r));
        byte[] related = RagRanker.encode(vector(.68, r));
        byte[] literal = RagRanker.encode(vector(.48, r));
        ranker.semantic(1, "cross-language answer", related);
        ranker.semantic(2, "keyword only", literal);
        ranker.finishSemantic();
        ranker.keyword(2, "keyword only", literal, -100);
        check(ranker.next().id == 1, "a common term must not bury a clear semantic match");

        ranker = new RagRanker(vector(1, r));
        byte[] near = RagRanker.encode(vector(.67, r));
        ranker.semantic(1, "other invoice", related);
        ranker.semantic(2, "matching invoice", near);
        ranker.finishSemantic();
        ranker.keyword(2, "matching invoice", near, -4);
        check(ranker.next().id == 2, "strong keyword settles a near tie");
        ranker.keyword(3, "other", RagRanker.encode(vector(.1, r)), -1e-6);
        ranker.keyword(4, "unique number", RagRanker.encode(vector(.1, r)), -5);
        check(ranker.next().id == 1 && ranker.next().id == 4, "lexical-only order");
        for (double bad : new double[] {Double.NaN, Double.NEGATIVE_INFINITY, 1})
            invalid(() -> new RagRanker(vector(1, r)).keyword(1, "invalid", near, bad));
    }

    public static void main(String[] args) {
        Random rng = new Random(11);
        fusion(rng);
        for (int i = 0; i < 80; i++) {
            float[] values = new float[768];
            ByteBuffer bytes = ByteBuffer.allocate(3072).order(ByteOrder.LITTLE_ENDIAN);
            for (int n = 0; n < values.length; n++) {
                values[n] = rng.nextFloat() * 2 - 1;
                bytes.putFloat(values[n]);
            }
            check(
                    Arrays.equals(bytes.array(), RagRanker.encode(values)),
                    "v1 little-endian storage");
            check(Arrays.equals(values, RagRanker.decode(bytes.array())), "v1 vector decode");
        }
        for (int size : new int[] {0, 1, 3071, 3073, 8192}) {
            invalid(() -> RagRanker.decode(new byte[size]));
            invalid(() -> new RagRanker(new float[768]).semantic(1, "x", new byte[size]));
        }
        for (float value :
                new float[] {Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
            float[] bad = new float[768];
            bad[27] = value;
            byte[] bytes =
                    ByteBuffer.allocate(3072)
                            .order(ByteOrder.LITTLE_ENDIAN)
                            .putFloat(27 * 4, value)
                            .array();
            invalid(() -> RagRanker.encode(bad));
            invalid(() -> RagRanker.decode(bytes));
            invalid(() -> new RagRanker(new float[768]).semantic(1, "x", bytes));
        }
        for (int i = 0; i < 64; i++) compare(i, i < 5 ? i : 125, i % 2 == 0);
        System.out.println("PASS: " + checks + " exact hybrid ranking and storage assertions");
    }
}
