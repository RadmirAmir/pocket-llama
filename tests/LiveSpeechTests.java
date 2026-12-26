package dev.pocketllama.voice;

import java.io.*;
import java.nio.*;
import java.nio.file.Files;
import java.util.*;

/** Pure host tests. When given model directories, also drive the actual Android inference core. */
public final class LiveSpeechTests {
    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Streaming regression");
    }

    private static float[] speaker(int i) {
        float[] v = new float[FastDiarClusters.DIM];
        v[i] = 1;
        return v;
    }

    private static void clusters() throws Exception {
        FastDiarClusters diar = new FastDiarClusters();
        for (int i = 0; i < 12; i++) diar.accept(speaker(0), true);
        check(diar.decidedMs() == 0);
        diar.accept(speaker(0), true);
        check(diar.decidedMs() == 80 && diar.at(40) == 1);
        for (int i = 13; i < 80; i++) diar.accept(speaker(i < 40 ? 0 : 1), true);
        check(diar.at(800) == 1);
        check(diar.at(4000) == 2);
        for (int i = 80; i < 100; i++) diar.accept(speaker(1), false);
        diar.finish();
        check(diar.decidedMs() == 8000 && diar.at(7990) == 0);
        diar.clear();
        FastDiarClusters shortClip = new FastDiarClusters();
        for (int i = 0; i < 11; i++) shortClip.accept(speaker(0), true);
        shortClip.finish();
        check(shortClip.at(0) == 1 && shortClip.decidedMs() == 880);
    }

    private static final class Words implements LiveTranscript.Sink {
        final List<String> text = new ArrayList<>();
        final Set<Integer> speakers = new TreeSet<>();
        final List<String> labels = new ArrayList<>();
        long last = -1, duration;

        @Override
        public void add(SpeechRecognizer.Word w, int speaker) {
            check(w.startMs >= last && w.endMs > w.startMs && w.endMs <= duration);
            check(!w.text.isEmpty() && speaker >= 0 && speaker <= 12);
            last = w.startMs;
            if (speaker != 0) speakers.add(speaker);
            labels.add(w.startMs + ":" + speaker);
            text.add(w.text);
        }
    }

    private static void probe(File models, File vad, List<String> clips) throws Exception {
        long start = System.nanoTime();
        try (LiveTranscript transcript = new LiveTranscript(models, vad)) {
            long ready = System.nanoTime();
            short[] block = new short[LiveTranscript.PACKET];
            int n = 0, first = -1;
            Words words = new Words();
            long count = 0;
            for (String name : clips) {
                byte[] raw = Files.readAllBytes(new File(name).toPath());
                check(raw.length % 2 == 0);
                ShortBuffer pcm =
                        ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
                while (pcm.hasRemaining()) {
                    block[n++] = pcm.get();
                    count++;
                    if (n == block.length) {
                        words.duration = count / 16;
                        String preview = transcript.accept(block, false, words);
                        if (!preview.isEmpty() && first < 0) first = (int) words.duration;
                        check(preview.length() <= 116);
                        n = 0;
                    }
                }
            }
            words.duration = count / 16;
            int before = words.text.size();
            long stopping = System.nanoTime();
            transcript.accept(Arrays.copyOf(block, n), true, words);
            long flushed = System.nanoTime();
            check(transcript.samples() == count);
            if (clips.isEmpty()) check(words.text.isEmpty());
            else check(!words.text.isEmpty() && !words.speakers.isEmpty() && first >= 0);
            try {
                transcript.accept(new short[0], true, words);
                throw new AssertionError("Duplicate flush accepted");
            } catch (IllegalStateException expected) {
            }
            System.out.printf(
                    Locale.ROOT,
                    "samples=%d load_s=%.3f inference_s=%.3f preview_audio_ms=%d words=%d"
                        + " flushed=%d flush_ms=%.3f speakers=%d%n",
                    count,
                    (ready - start) / 1e9,
                    (flushed - ready) / 1e9,
                    first,
                    words.text.size(),
                    words.text.size() - before,
                    (flushed - stopping) / 1e6,
                    words.speakers.size());
            System.out.println(String.join(" ", words.labels));
            if (!clips.isEmpty()) System.out.println(String.join(" ", words.text));
        }
    }

    public static void main(String[] args) throws Exception {
        System.setOut(new PrintStream(System.out, true, "UTF-8"));
        clusters();
        if (args.length >= 2)
            probe(
                    new File(args[0]),
                    new File(args[1]),
                    Arrays.asList(args).subList(2, args.length));
        else System.out.println("FASTDIAR clustering OK");
    }
}
