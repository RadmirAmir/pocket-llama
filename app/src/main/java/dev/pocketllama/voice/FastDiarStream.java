package dev.pocketllama.voice;

import ai.onnxruntime.OnnxTensor;

import java.io.File;
import java.io.IOException;
import java.nio.FloatBuffer;
import java.util.Arrays;

/** Duet's stateful export of Microsoft's FASTDIAR Medium. Audio and VAD share the same clock. */
final class FastDiarStream implements AutoCloseable {
    private final RecurrentGraph encoder;
    private final SpeechModels.Vad vad;
    private final SpeechRegions.VadLevel level = new SpeechRegions.VadLevel();
    private final FastDiarClusters clusters = new FastDiarClusters();
    private final float[] window = new float[512];
    private final float[] probabilities = new float[10];

    FastDiarStream(File dir, File vadDir) throws Exception {
        vad = new SpeechModels.Vad(vadDir);
        try {
            encoder = new RecurrentGraph(new File(dir, "encoder.onnx"), 1, 1, 1);
        } catch (Exception | Error failure) {
            vad.close();
            throw failure;
        }
    }

    void push(float[] padded, int count) throws Exception {
        for (int i = 0; i < probabilities.length; i++) {
            System.arraycopy(padded, i * 512, window, 0, 512);
            level.adjust(window, window.length);
            probabilities[i] = vad.probability(window, 512);
            if (!Float.isFinite(probabilities[i])) throw new IOException("Invalid VAD score");
        }
        try (OnnxTensor audio = RecurrentGraph.floats(FloatBuffer.wrap(padded), 1, padded.length)) {
            encoder.step(audio);
        }
        FloatBuffer vectors = encoder.output(0).getFloatBuffer();
        if (vectors.remaining() != 4 * FastDiarClusters.DIM)
            throw new IOException("FASTDIAR shape");
        for (int i = 0; i * 1280 < count; i++) {
            float[] v = new float[FastDiarClusters.DIM];
            vectors.get(v);
            int lo = i * 1280 / 512, hi = ((i + 1) * 1280 - 1) / 512;
            float p = 0;
            for (int j = lo; j <= hi; j++) p = Math.max(p, probabilities[j]);
            clusters.accept(v, p >= 0.5f);
        }
    }

    void finish() {
        clusters.finish();
    }

    long decidedMs() {
        return clusters.decidedMs();
    }

    int at(long timeMs) {
        return clusters.at(timeMs);
    }

    @Override
    public void close() throws Exception {
        Arrays.fill(window, 0);
        clusters.clear();
        try {
            encoder.close();
        } finally {
            vad.close();
        }
    }
}
