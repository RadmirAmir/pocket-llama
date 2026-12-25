package dev.pocketllama.voice;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.PrintWriter;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Feed public test clips through the production VAD, windowing, feature and CTC code. */
public final class FleursProbe implements Transcription.Checkpoints {
    private final StringBuilder text = new StringBuilder();
    private String previous = "";
    private long previousEnd = -10000;
    private int parts, calls;
    private long samplesRead;

    @Override
    public boolean contains(int part) {
        return false;
    }

    @Override
    public void commit(int part, List<SpeechRecognizer.Word> words, long start, long end) {
        if (part != parts++) throw new AssertionError("Out-of-order part");
        boolean first = true;
        for (SpeechRecognizer.Word word : words) {
            long midpoint = (word.startMs + word.endMs) / 2;
            if (midpoint < start || midpoint >= end) continue;
            if (first && word.text.equalsIgnoreCase(previous) && word.startMs <= previousEnd)
                continue;
            text.append(word.text).append(' ');
            previous = word.text;
            previousEnd = word.endMs;
            first = false;
        }
    }

    private static List<SpeechRegions.Span> detect(File dir, float[] pcm) throws Exception {
        List<SpeechRegions.Span> spans = new ArrayList<>();
        SpeechRegions regions =
                new SpeechRegions(pcm.length, (index, batch) -> spans.addAll(batch));
        float[] block = new float[512];
        // A fresh Silero state per recording, as in SpeechService.
        SpeechRegions.VadLevel level = new SpeechRegions.VadLevel();
        try (SpeechModels.Vad vad = new SpeechModels.Vad(dir)) {
            for (int i = 0; i < pcm.length; i += block.length) {
                int count = Math.min(block.length, pcm.length - i);
                System.arraycopy(pcm, i, block, 0, count);
                level.adjust(block, count);
                regions.accept(vad.probability(block, count), count);
            }
        }
        regions.finish();
        return spans;
    }

    private static float[] read(DataInputStream in, int samples) throws Exception {
        if (samples < 320 || samples > 16000 * 60) throw new IllegalArgumentException();
        byte[] bytes = new byte[2 * samples];
        in.readFully(bytes);
        ShortBuffer view = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        float[] values = new float[samples];
        for (int i = 0; i < samples; i++) values[i] = view.get() / 32768f;
        return values;
    }

    public static void main(String[] args) throws Exception {
        PrintWriter report = new PrintWriter(System.out, true, StandardCharsets.UTF_8);
        File models = new File(args[0]);
        boolean whole = "whole".equals(args[1]);
        try (SpeechModels.Asr asr = new SpeechModels.Asr(models, 2);
                DataInputStream in = new DataInputStream(new BufferedInputStream(System.in))) {
            int samples;
            while ((samples = in.readInt()) != 0) {
                float[] pcm = read(in, samples);
                FleursProbe output = new FleursProbe();
                long begin = System.nanoTime();
                List<SpeechRegions.Span> spans =
                        whole ? List.of(new SpeechRegions.Span(0, samples)) : detect(models, pcm);
                long split = System.nanoTime();
                if (whole) {
                    output.commit(0, asr.recognize(pcm, 0), 0, samples / 16);
                    output.calls = 1;
                    output.samplesRead = samples;
                } else {
                    Transcription pipeline =
                            new Transcription(
                                    samples,
                                    (off, buffer, n) -> {
                                        System.arraycopy(pcm, (int) off, buffer, 0, n);
                                        output.calls++;
                                        output.samplesRead += n;
                                        return n;
                                    },
                                    asr,
                                    output,
                                    () -> {},
                                    (done, total) -> {});
                    for (SpeechRegions.Span span : spans) pipeline.accept(span.start, span.end);
                    pipeline.finish();
                }
                long end = System.nanoTime();
                report.println(
                        "FLEURS\t"
                                + samples
                                + "\t"
                                + spans.size()
                                + "\t"
                                + output.parts
                                + "\t"
                                + (split - begin)
                                + "\t"
                                + (end - split)
                                + "\t"
                                + output.calls
                                + "\t"
                                + output.samplesRead
                                + "\t"
                                + output.text.toString().trim());
            }
        }
    }
}
