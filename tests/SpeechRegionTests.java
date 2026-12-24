import dev.pocketllama.voice.SpeechRegions;

import java.util.*;

/** The previous sample boundary policy is also the resume contract for existing word offsets. */
public final class SpeechRegionTests {
    private static int comparisons;

    private static void verify(float[] scores, int lastSize) throws Exception {
        List<String> old = new ArrayList<>(), current = new ArrayList<>();
        long total = (scores.length - 1L) * 512 + lastSize;
        long start = -1, raw = 0, last = 0;
        SpeechRegions regions =
                new SpeechRegions(
                        total,
                        (first, spans) -> {
                            if (first != current.size() || spans.isEmpty() || spans.size() > 64)
                                throw new AssertionError("Region batch");
                            for (SpeechRegions.Span span : spans)
                                current.add(span.start + "/" + span.end);
                        });
        for (int i = 0; i < scores.length; i++) {
            long pos = i * 512L;
            float p = scores[i];
            int size = i == scores.length - 1 ? lastSize : 512;
            if (p >= .5) {
                if (start < 0) {
                    start = Math.max(0, pos - 3840);
                    raw = pos;
                }
                last = pos + size;
            } else if (start >= 0 && p >= .35) last = pos + size;
            if (start >= 0 && pos - last >= 10400) {
                if (last - raw >= 4000) old.add(start + "/" + Math.min(total, last + 3840));
                start = -1;
            }
            regions.accept(p, size);
        }
        if (start >= 0 && last - raw >= 4000) old.add(start + "/" + Math.min(total, last + 3840));
        regions.finish();
        if (!old.equals(current))
            throw new AssertionError("VAD boundaries " + old + " vs " + current);
        comparisons += scores.length;
    }

    public static void main(String[] args) throws Exception {
        Random rng = new Random(548316);
        float[] thresholds = {0, .2f, .35f, Math.nextUp(.35f), Math.nextDown(.5f), .5f, 1};
        for (int i = 0; i < 150; i++) {
            float[] scores = new float[1 + rng.nextInt(999)];
            for (int j = 0; j < scores.length; j++)
                scores[j] = j % 76 > 44 ? 0 : thresholds[rng.nextInt(thresholds.length)];
            verify(scores, 1 + rng.nextInt(512));
        }
        for (int tail : new int[] {1, 415, 416, 417, 512}) {
            float[] minimum = new float[8];
            Arrays.fill(minimum, 1);
            verify(minimum, tail);
        }
        float[] many = new float[32 * 251];
        for (int i = 0; i < many.length; i++) many[i] = i % 32 < 9 ? .9f : 0;
        verify(many, 512);
        SpeechRegions incomplete =
                new SpeechRegions(
                        999,
                        (first, spans) -> {
                            throw new AssertionError("Unexpected publish");
                        });
        incomplete.accept(.6f, 512);
        try {
            incomplete.finish();
            throw new AssertionError("Premature completion");
        } catch (IllegalStateException expected) {
        }
        try {
            incomplete.accept(Float.NaN, 1);
            throw new AssertionError("NaN score");
        } catch (IllegalArgumentException expected) {
        }
        System.out.println(
                "PASS " + comparisons + " VAD windows, thresholds, batches and short tails");
    }
}
