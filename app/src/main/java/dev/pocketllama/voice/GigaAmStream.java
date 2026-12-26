package dev.pocketllama.voice;

import static dev.pocketllama.voice.RecurrentGraph.*;

import ai.onnxruntime.OnnxTensor;

import java.io.*;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.util.*;

/** GigaAM v4 E2E RNN-T, greedy decoding with 640 ms future context and cached encoder. */
final class GigaAmStream implements AutoCloseable {
    private static final int BLANK = 1024, CHUNK = 10240, HOP = 160;
    private final SignalFeatures mel = new SignalFeatures(false);
    private final String[] vocabulary = new String[BLANK + 1];
    private final float[] samples = new float[CHUNK + HOP];
    private final float[] frame = new float[768];
    private final StringBuilder word = new StringBuilder();
    private final Deque<SpeechRecognizer.Word> words = new ArrayDeque<>();
    private RecurrentGraph front, encoder, predictor, join;
    private int used;
    private long timeMs, startMs, endMs;
    private FloatBuffer prediction;
    private boolean finished;

    GigaAmStream(File dir) throws Exception {
        try (BufferedReader in =
                Files.newBufferedReader(new File(dir, "tokens.e2e.txt").toPath())) {
            for (int i = 0; i <= BLANK; i++) {
                String line = in.readLine(), suffix = " " + i;
                if (line == null || !line.endsWith(suffix)) throw new IOException("GigaAM tokens");
                vocabulary[i] = line.substring(0, line.length() - suffix.length());
            }
            if (!"<blk>".equals(vocabulary[BLANK]) || in.readLine() != null)
                throw new IOException("GigaAM vocabulary");
        }
        try {
            front = graph(dir, "stream_frontend", 2, 2);
            encoder = graph(dir, "stream_step.int8", 2, 2);
            predictor = graph(dir, "e2e_decoder", 1, 1);
            join = graph(dir, "e2e_joint", 2, 1);
            predict(BLANK);
        } catch (Exception | Error failure) {
            close();
            throw failure;
        }
    }

    private static RecurrentGraph graph(File dir, String name, int inputs, int outputs)
            throws Exception {
        return new RecurrentGraph(
                new File(dir, "v4_rnnt_640ms_" + name + ".onnx"),
                name.startsWith("stream") ? 2 : 1,
                inputs,
                outputs);
    }

    void push(float[] packet, int count) throws Exception {
        if (finished || count < 0 || count > packet.length) throw new IllegalArgumentException();
        int at = 0;
        while (at < count) {
            int take = Math.min(count - at, samples.length - used);
            System.arraycopy(packet, at, samples, used, take);
            used += take;
            at += take;
            if (used == samples.length) {
                encode(64);
                // 20 ms STFT with 10 ms hop. Reuse the last half-window across blocks.
                System.arraycopy(samples, CHUNK, samples, 0, HOP);
                used = HOP;
            }
        }
    }

    void finish() throws Exception {
        if (finished) return;
        finished = true;
        if (used > HOP) {
            Arrays.fill(samples, used, samples.length, 0);
            encode(Math.max(1, (used - HOP) / HOP));
        }
        emit();
    }

    private void encode(int valid) throws Exception {
        try (OnnxTensor features = floats(mel.input(samples), 1, 64, 64);
                OnnxTensor length = integer(valid, 1)) {
            front.step(features, length);
        }
        encoder.step(front.output(0), front.output(1));
        int count = Math.toIntExact(encoder.output(1).getLongBuffer().get(0));
        FloatBuffer encoded = encoder.output(0).getFloatBuffer();
        int stride = encoded.remaining() / frame.length;
        if (count < 1
                || count > 16
                || count > stride
                || stride * frame.length != encoded.remaining())
            throw new IOException("GigaAM encoder output");
        for (int t = 0; t < count; t++, timeMs += 40) {
            for (int i = 0; i < frame.length; i++) frame[i] = encoded.get(i * stride + t);
            try (OnnxTensor input = floats(FloatBuffer.wrap(frame), 1, 768, 1)) {
                for (int k = 0; k < 10; k++) {
                    try (OnnxTensor decoder = floats(prediction.duplicate(), 1, 320, 1)) {
                        join.step(input, decoder);
                    }
                    FloatBuffer logits = join.output(0).getFloatBuffer();
                    if (logits.remaining() != BLANK + 1) throw new IOException("GigaAM logits");
                    int best = 0;
                    for (int i = 1; i <= BLANK; i++) if (logits.get(i) > logits.get(best)) best = i;
                    if (!Float.isFinite(logits.get(best))) throw new IOException("GigaAM score");
                    if (best == BLANK) break;
                    if (best != 0) piece(vocabulary[best]);
                    predict(best);
                }
            }
        }
    }

    private void predict(int token) throws Exception {
        try (OnnxTensor label = integer(token, 1, 1)) {
            predictor.step(label);
        }
        prediction = predictor.output(0).getFloatBuffer();
    }

    private void piece(String token) {
        if (token.startsWith("▁") || word.length() >= 96 || timeMs - endMs > 1600) emit();
        if (word.length() == 0) startMs = timeMs;
        word.append(token.startsWith("▁") ? token.substring(1) : token);
        endMs = timeMs + 40;
    }

    private void emit() {
        if (word.length() != 0)
            words.add(new SpeechRecognizer.Word(word.toString(), startMs, endMs));
        word.setLength(0);
    }

    Deque<SpeechRecognizer.Word> pending() {
        return words;
    }

    String partial() {
        return word.toString();
    }

    @Override
    public void close() throws Exception {
        Arrays.fill(samples, 0);
        Arrays.fill(frame, 0);
        mel.release();
        words.clear();
        try (RecurrentGraph a = front;
                RecurrentGraph b = encoder;
                RecurrentGraph c = predictor;
                RecurrentGraph d = join) {
            prediction = null;
        }
    }
}
