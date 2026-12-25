import dev.pocketllama.voice.SpeakerDiarization;
import dev.pocketllama.voice.WordSpeakers;

import java.io.IOException;
import java.util.*;

public final class SpeakerDiarizationTests {
    static int checks;

    static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
        checks++;
    }

    interface Action {
        void run() throws Exception;
    }

    static void fails(Action action, String label) throws Exception {
        try {
            action.run();
        } catch (IOException | InterruptedException expected) {
            checks++;
            return;
        }
        throw new AssertionError(label);
    }

    static void wordEdges() {
        // A clipped pronoun, a direct hit, a clipped trailing syllable.
        long[] times = {940, 1420, 2000};
        WordSpeakers cam = new WordSpeakers(times, false);
        cam.add(1000, 2000, 2, 0.82);
        check(cam.at(0) == 0 && cam.at(2) == 0, "point lookups stay half-open");
        check(cam.forWord(0, 880, 1000) == 2, "first word touches confident window");
        check(cam.forWord(1, 1210, 1630) == 2, "centered word");
        check(cam.forWord(2, 1680, 2320) == 2, "last word midpoint at exclusive end");
        check(cam.forWord(0, 881, 999) == 0, "never extend through silence");
        check(cam.forWord(2, 2000, 2001) == 0, "no word overlap after the edge");
        WordSpeakers distant = new WordSpeakers(new long[] {919, 1400, 2081}, false);
        distant.add(1000, 2000, 2, .93);
        check(
                distant.forWord(0, 838, 1000) == 0 && distant.forWord(2, 1900, 2262) == 0,
                "bounded by time");
        WordSpeakers pause = new WordSpeakers(new long[] {940, 2370}, false);
        pause.add(1000, 3000, 1, .77);
        check(pause.forWord(0, 880, 1000) == 0, "no distant neighbor across a pause");
        WordSpeakers isolated = new WordSpeakers(new long[] {940}, false);
        isolated.add(1000, 2000, 1, .93);
        check(isolated.forWord(0, 880, 1000) == 0, "no other word as evidence");
        WordSpeakers gap = new WordSpeakers(new long[] {1200, 1510, 1860}, false);
        gap.add(1000, 1500, 1, .93);
        gap.add(1540, 2000, 1, .85);
        check(gap.forWord(1, 1480, 1540) == 0, "never fill an interior gap");
        WordSpeakers neural = new WordSpeakers(times, true);
        neural.add(1000, 2000, 2, 1);
        check(
                neural.forWord(0, 880, 1000) == 0 && neural.forWord(2, 1680, 2320) == 0,
                "neural timeline unchanged");
        for (int other : new int[] {0, 1, 2, 13}) {
            for (boolean reverse : new boolean[] {false, true}) {
                WordSpeakers mixed = new WordSpeakers(times, false);
                if (!reverse) mixed.add(1000, 2000, 2, .82);
                mixed.add(1100, 1700, other, other == 2 ? .47 : .78);
                if (reverse) mixed.add(1000, 2000, 2, .82);
                check(
                        mixed.forWord(0, 880, 1000) == 0 && mixed.forWord(2, 1680, 2320) == 0,
                        "weak, unassigned, conflicting or invalid windows disable fallback in any"
                                + " order");
            }
        }
    }

    static void compareWordSpeakers() {
        long[] edges = {999, 0, 1000, 500, 2000, 700, 650};
        WordSpeakers boundary = new WordSpeakers(edges, true);
        boundary.add(500, 2000, 6, 1);
        boundary.add(0, 1000, 1, 1);
        boundary.add(500, 700, 2, 1);
        int[] ids = {6, 1, 6, 2, 0, 6, 2};
        for (int i = 0; i < edges.length; i++)
            check(boundary.at(i) == ids[i], "half-open overlap and equal onset");

        Random rng = new Random(218513);
        for (int trial = 0; trial < 100; trial++) {
            int count = rng.nextInt(80) + 1, n = rng.nextInt(90);
            long[] times = rng.longs(count, 0, 16000).toArray();
            WordSpeakers cam = new WordSpeakers(times, false);
            WordSpeakers neural = new WordSpeakers(times, true);
            int[][] spans = new int[n][4];
            for (int[] span : spans) {
                span[0] = rng.nextInt(15) * 1000;
                span[1] = span[0] + 1 + rng.nextInt(2000);
                span[2] = 1 + rng.nextInt(8);
                span[3] = rng.nextInt(110) - 10;
                cam.add(span[0], span[1], span[2], span[3]);
                neural.add(span[0], span[1], span[2], span[3]);
            }
            for (int i = 0; i < count; i++) {
                long t = times[i];
                int latest = -1, best = 0;
                double[] votes = new double[13];
                for (int[] s : spans)
                    if (s[0] <= t && s[1] > t) {
                        if (s[0] > latest || s[0] == latest && s[2] < best) {
                            latest = s[0];
                            best = s[2];
                        }
                        double half = (s[1] - s[0]) / 2.0;
                        votes[s[2]] +=
                                Math.max(0.1, 1 - Math.abs(t - s[0] - half) / half)
                                        * Math.max(0, s[3]);
                    }
                check(neural.at(i) == best, "match individual interval query");
                best = 0;
                for (int j = 1; j < votes.length; j++) if (votes[j] > votes[best]) best = j;
                check(cam.at(i) == best, "match individual CAM++ weighted query");
            }
        }
    }

    public static void main(String[] args) throws Exception {
        compareWordSpeakers();
        wordEdges();
        var parsed = SpeakerDiarization.segments(new double[] {1, 3, 7, 0, 2, 0}, 32000);
        check(parsed.get(0).speaker == 1, "channel zero is speaker one, never unknown");
        check(parsed.get(1).speaker == 8, "last channel is speaker eight");
        check(parsed.get(1).endMs == 2000, "tail padding clipped to actual duration");
        check(parsed.get(0).endMs > parsed.get(1).startMs, "overlap preserved");
        check(
                SpeakerDiarization.segments(new double[0], 16000).isEmpty(),
                "silence is a valid empty result");
        for (double[] invalid :
                new double[][] {
                    {0, 1},
                    {0, 1, -1},
                    {0, 1, 8},
                    {0, 1, 0.5},
                    {Double.NaN, 1, 0},
                    {0, Double.POSITIVE_INFINITY, 0},
                    {-1, 1, 0},
                    {2, 1, 0},
                    {0, 50, 0}
                })
            fails(
                    () -> SpeakerDiarization.segments(invalid, 16000),
                    "reject malformed or incompatible timeline");
        List<Integer> sizes = new ArrayList<>();
        List<float[]> buffers = new ArrayList<>();
        int[] finished = {0};
        long[] progress = {0};
        SpeakerDiarization.Engine engine =
                new SpeakerDiarization.Engine() {
                    public void push(float[] audio) {
                        sizes.add(audio.length);
                        buffers.add(audio);
                    }

                    public double[] finish() {
                        finished[0]++;
                        return new double[] {0, 2.1, 0};
                    }
                };
        var result =
                SpeakerDiarization.run(
                        32007,
                        (at, b) -> {
                            check(b[0] == 0f, "no samples carried forward");
                            Arrays.fill(b, .25f);
                            return b.length;
                        },
                        engine,
                        () -> {},
                        (at, total) -> {
                            check(at > progress[0] && at <= total, "monotonic progress");
                            progress[0] = at;
                        });
        check(
                sizes.equals(Arrays.asList(16000, 16000, 7)),
                "bounded blocks and exact partial tail");
        check(
                buffers.get(0) == buffers.get(1) && buffers.get(1) != buffers.get(2),
                "one reusable full block and a short tail");
        check(
                finished[0] == 1 && result.size() == 1 && progress[0] == 32007,
                "finish once after every sample");
        check(
                buffers.stream()
                        .allMatch(
                                b -> {
                                    for (float x : b) if (x != 0) return false;
                                    return true;
                                }),
                "decrypted input wiped after push");
        boolean[] cancel = {false};
        SpeakerDiarization.Engine cancelled =
                new SpeakerDiarization.Engine() {
                    public void push(float[] audio) {
                        cancel[0] = true;
                    }

                    public double[] finish() {
                        throw new AssertionError("cancelled stream must not finish");
                    }
                };
        fails(
                () ->
                        SpeakerDiarization.run(
                                16000,
                                (at, block) -> block.length,
                                cancelled,
                                () -> {
                                    if (cancel[0]) throw new InterruptedException();
                                },
                                (at, total) -> {}),
                "cancel during inference discards result");
        SpeakerDiarization.Engine late =
                new SpeakerDiarization.Engine() {
                    public void push(float[] audio) {}

                    public double[] finish() {
                        cancel[0] = true;
                        return new double[] {0, 1, 0};
                    }
                };
        cancel[0] = false;
        fails(
                () ->
                        SpeakerDiarization.run(
                                16000,
                                (at, block) -> block.length,
                                late,
                                () -> {
                                    if (cancel[0]) throw new InterruptedException();
                                },
                                (at, total) -> {}),
                "cancel during finish discards late speaker map");
        fails(
                () ->
                        SpeakerDiarization.run(
                                16000,
                                (at, block) -> block.length - 1,
                                engine,
                                () -> {},
                                (at, total) -> {}),
                "truncated decrypted audio rejected");
        float[][] partial = {null};
        fails(
                () ->
                        SpeakerDiarization.run(
                                27,
                                (at, block) -> {
                                    Arrays.fill(block, .75f);
                                    partial[0] = block;
                                    throw new IOException("read failed");
                                },
                                engine,
                                () -> {},
                                (at, total) -> {}),
                "failed read");
        check(Arrays.equals(partial[0], new float[27]), "wipe partially read audio on failure");
        check(
                SpeakerDiarization.supported("cam++")
                        && SpeakerDiarization.supported("nemotron-q8-v1")
                        && !SpeakerDiarization.supported("other"),
                "explicit versioned engine allowlist");
        System.out.println("Speaker diarization: " + checks + " checks passed");
    }
}
