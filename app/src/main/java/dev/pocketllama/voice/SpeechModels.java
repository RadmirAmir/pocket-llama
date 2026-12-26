package dev.pocketllama.voice;

import ai.onnxruntime.*;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * ONNX sessions live in :speech or :speechLive, outside the recording/UI process. CPU INT8, sequential
 * execution, no spinning, no persistent large allocation arena.
 */
public final class SpeechModels {
    private SpeechModels() {}

    private static final OrtEnvironment ENV = OrtEnvironment.getEnvironment();

    public static OrtSession open(File file, int threads) throws OrtException {
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(Math.max(1, Math.min(4, threads)));
            options.setInterOpNumThreads(1);
            options.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL);
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            options.setCPUArenaAllocator(false);
            options.setMemoryPatternOptimization(false);
            options.addConfigEntry("session.intra_op.allow_spinning", "0");
            options.addConfigEntry("session.inter_op.allow_spinning", "0");
            return ENV.createSession(file.getAbsolutePath(), options);
        }
    }

    public static final class Asr implements SpeechRecognizer {
        private final OrtSession session;
        private final SignalFeatures frontend = new SignalFeatures(false);
        private final GigaAmCtc decoder;
        private final OrtSession.RunOptions run;
        private boolean closed;

        public Asr(File dir, int threads) throws Exception {
            try (BufferedReader reader =
                    java.nio.file.Files.newBufferedReader(
                            new File(dir, "tokens.txt").toPath(), StandardCharsets.UTF_8)) {
                decoder = new GigaAmCtc(reader);
            }
            session = open(new File(dir, "gigaam-v4.int8.onnx"), threads);
            try {
                run = new OrtSession.RunOptions();
            } catch (Exception | Error failure) {
                session.close();
                throw failure;
            }
        }

        @Override
        // Cancellation can race with the worker's final release of native run options.
        public synchronized void cancel() {
            if (closed) return;
            try {
                run.setTerminate(true);
            } catch (Exception ignored) {
            }
        }

        @Override
        public List<Word> recognize(float[] pcm, long offsetMs) throws Exception {
            return recognize(pcm, pcm.length, offsetMs);
        }

        @Override
        public List<Word> recognize(float[] pcm, int samples, long offsetMs) throws Exception {
            if (samples < 0 || samples > pcm.length) throw new IllegalArgumentException("PCM size");
            if (samples > 16000 * 30) throw new IOException("ASR окно превышает 30 секунд");
            if (samples < 320) return Collections.emptyList();
            int first = 0;
            while (first < samples && pcm[first] == 0f) first++;
            if (first == samples) return Collections.emptyList();
            int frames = frontend.frames(samples);
            try (OnnxTensor features =
                            OnnxTensor.createTensor(
                                    ENV, frontend.input(pcm, samples), new long[] {1, 64, frames});
                    OnnxTensor length =
                            OnnxTensor.createTensor(
                                    ENV, LongBuffer.wrap(new long[] {frames}), new long[] {1})) {
                Map<String, OnnxTensor> inputs = new HashMap<>();
                inputs.put("features", features);
                inputs.put("feature_lengths", length);
                try (OrtSession.Result result = session.run(inputs, run)) {
                    OnnxTensor probs =
                            (OnnxTensor)
                                    result.get("log_probs")
                                            .orElseThrow(
                                                    () ->
                                                            new IOException(
                                                                    "GigaAM v4: missing"
                                                                            + " log_probs"));
                    long[] shape = probs.getInfo().getShape();
                    if (shape.length != 3 || shape[0] != 1 || shape[2] != GigaAmCtc.CLASSES)
                        throw new IOException("Expected GigaAM v4 E2E CTC (146 classes)");
                    long[] valid =
                            (long[])
                                    result.get("encoded_lengths")
                                            .orElseThrow(
                                                    () ->
                                                            new IOException(
                                                                    "GigaAM v4: missing"
                                                                            + " encoded_lengths"))
                                            .getValue();
                    if (valid.length != 1) throw new IOException("GigaAM v4: invalid batch");
                    return decoder.decode(
                            probs.getFloatBuffer(),
                            Math.toIntExact(shape[1]),
                            Math.toIntExact(valid[0]),
                            samples,
                            offsetMs);
                }
            }
        }

        @Override
        public synchronized void close() throws OrtException {
            if (closed) return;
            closed = true;
            frontend.release();
            try {
                session.close();
            } finally {
                run.close();
            }
        }
    }

    public static final class Speaker implements AutoCloseable {
        private final OrtSession session;
        private final SignalFeatures frontend = new SignalFeatures(true);

        public Speaker(File dir, int threads) throws Exception {
            session = open(new File(dir, "campplus.onnx"), threads);
        }

        public float[] embed(float[] pcm) throws Exception {
            return embed(pcm, pcm.length);
        }

        public float[] embed(float[] pcm, int samples) throws Exception {
            FloatBuffer features = frontend.input(pcm, samples);
            try (OnnxTensor f =
                            OnnxTensor.createTensor(
                                    ENV, features, new long[] {1, frontend.frames(samples), 80});
                    OrtSession.Result result = session.run(Collections.singletonMap("x", f))) {
                FloatBuffer b = ((OnnxTensor) result.get(0)).getFloatBuffer();
                float[] v = new float[b.remaining()];
                b.get(v);
                return SpeakerClusters.normalize(v);
            }
        }

        @Override
        public void close() throws OrtException {
            frontend.release();
            session.close();
        }
    }

    /** Silero v5, 16 kHz. One recurrent state and one 64-sample context per recording. */
    public static final class Vad implements AutoCloseable {
        private static final int WINDOW = 512;
        private static final int CONTEXT = 64;
        private static final float[] ZERO = new float[WINDOW + CONTEXT];

        private final OrtSession session;
        private final Map<String, OnnxTensor> inputs = new LinkedHashMap<>();
        private final Map<String, OnnxTensor> outputs = new LinkedHashMap<>();
        private final FloatBuffer input = floats(CONTEXT + WINDOW);
        private final FloatBuffer score = floats(1);
        private final FloatBuffer stateA = floats(256);
        private final FloatBuffer stateB = floats(256);
        private final float[] context = new float[CONTEXT];
        private boolean closed;

        private static FloatBuffer floats(int length) {
            return ByteBuffer.allocateDirect(length * Float.BYTES)
                    .order(ByteOrder.nativeOrder())
                    .asFloatBuffer();
        }

        public Vad(File dir) throws Exception {
            session = open(new File(dir, "silero.onnx"), 1);
            try {
                LongBuffer rate =
                        ByteBuffer.allocateDirect(Long.BYTES)
                                .order(ByteOrder.nativeOrder())
                                .asLongBuffer();
                rate.put(0, 16000L);
                inputs.put(
                        "input",
                        OnnxTensor.createTensor(ENV, input, new long[] {1, CONTEXT + WINDOW}));
                inputs.put("sr", OnnxTensor.createTensor(ENV, rate, new long[] {}));
                inputs.put("state", OnnxTensor.createTensor(ENV, stateA, new long[] {2, 1, 128}));
                outputs.put("output", OnnxTensor.createTensor(ENV, score, new long[] {1, 1}));
                outputs.put("stateN", OnnxTensor.createTensor(ENV, stateB, new long[] {2, 1, 128}));
            } catch (Exception | Error failure) {
                try {
                    close();
                } catch (Exception cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            }
        }

        public synchronized float probability(float[] pcm, int count) throws Exception {
            if (closed) throw new IllegalStateException("VAD closed");
            int valid = Math.min(WINDOW, count);
            if (valid < 0 || valid > pcm.length)
                throw new IllegalArgumentException("Invalid PCM length");
            input.clear();
            input.put(context).put(pcm, 0, valid);
            if (valid < WINDOW) input.put(ZERO, 0, WINDOW - valid);
            input.rewind();
            // Each tensor is backed by one direct buffer for this session. ORT leaves
            // pinned outputs owned by the caller. Never alias input and output state.
            try (OrtSession.Result result = session.run(inputs, outputs)) {
                if (result.size() != outputs.size())
                    throw new IOException("Silero VAD: incomplete output");
                OnnxTensor previous = inputs.get("state");
                inputs.put("state", outputs.get("stateN"));
                outputs.put("stateN", previous);
                input.position(WINDOW);
                input.get(context);
                input.rewind();
                return score.get(0);
            }
        }

        private static void clear(FloatBuffer data) {
            data.clear();
            data.put(ZERO, 0, data.capacity());
            data.rewind();
        }

        @Override
        public synchronized void close() throws OrtException {
            if (closed) return;
            closed = true;
            try {
                for (OnnxTensor tensor : inputs.values()) tensor.close();
                for (OnnxTensor tensor : outputs.values()) tensor.close();
                inputs.clear();
                outputs.clear();
            } finally {
                clear(input);
                clear(score);
                clear(stateA);
                clear(stateB);
                Arrays.fill(context, 0);
                session.close();
            }
        }
    }
}
