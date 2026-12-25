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

    private static void checkLevelHistory() {
        SpeechRegions.VadLevel levels = new SpeechRegions.VadLevel();
        float[] block = new float[512];
        block[0] = .001f;
        levels.adjust(block, block.length);
        if (block[0] != .001f) throw new AssertionError("No reference yet");
        block[1] = -.9f;
        levels.adjust(block, block.length);
        if (block[0] != .001f || block[1] != -.9f)
            throw new AssertionError("Loud signal changed");

        // The trailing loud sample must not enter the valid prefix or affect gain.
        block[0] = 0;
        for (int i = 0; i < 80; i++) {
            levels.adjust(block, 1);
            if (block[0] != 0) throw new AssertionError("Invented speech");
        }
        block[0] = -.0001f;
        levels.adjust(block, 1);
        if (block[0] != -.0016f || block[1] != -.9f)
            throw new AssertionError("Bounded gain or stale tail");
        block[0] = .01f;
        levels.adjust(block, 1);
        if (Math.abs(block[0] - .04f) > .000001f)
            throw new AssertionError("Target level");
        block[0] = .95f;
        levels.adjust(block, 1);
        if (block[0] != .95f) throw new AssertionError("Attack on loud voice");
        for (int i = 0; i < 10_000; i++) {
            block[0] = .001f;
            levels.adjust(block, 1);
            if (block[0] < .001f || block[0] > .016f) throw new AssertionError("Gain cap");
        }
        if (block[0] != .001f) throw new AssertionError("Expired reference");
        for (int count : new int[] {-1, 0, 2, 513}) {
            try {
                levels.adjust(new float[1], count);
                throw new AssertionError("Bad VAD count");
            } catch (IllegalArgumentException expected) {
            }
        }
        try {
            levels.adjust(new float[] {Float.NaN}, 1);
            throw new AssertionError("Nonfinite samples");
        } catch (IllegalArgumentException expected) {
        }
    }

    public static void main(String[] args) throws Exception {
        checkLevelHistory();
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
