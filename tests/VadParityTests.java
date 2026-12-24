package dev.pocketllama.photo;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

import dev.pocketllama.voice.SpeechModels;

import java.io.File;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/** Compare the pinned buffers to an independent, freshly allocated Silero step on the same CPU. */
public final class VadParityTests {
    private static final class Reference implements AutoCloseable {
        private final OrtEnvironment env = OrtEnvironment.getEnvironment();
        private final OrtSession session;
        private final float[] context = new float[64], state = new float[256];

        Reference(File root) throws Exception {
            session = SpeechModels.open(new File(root, "silero.onnx"), 1);
        }

        float run(float[] pcm, int count) throws Exception {
            float[] samples = new float[576];
            System.arraycopy(context, 0, samples, 0, 64);
            System.arraycopy(pcm, 0, samples, 64, Math.min(count, 512));
            try (OnnxTensor input =
                            OnnxTensor.createTensor(
                                    env, FloatBuffer.wrap(samples), new long[] {1, 576});
                    OnnxTensor memory =
                            OnnxTensor.createTensor(
                                    env, FloatBuffer.wrap(state), new long[] {2, 1, 128});
                    OnnxTensor rate =
                            OnnxTensor.createTensor(
                                    env, LongBuffer.wrap(new long[] {16000}), new long[] {})) {
                Map<String, OnnxTensor> inputs = new HashMap<>();
                inputs.put("input", input);
                inputs.put("state", memory);
                inputs.put("sr", rate);
                try (OrtSession.Result result = session.run(inputs)) {
                    ((OnnxTensor) result.get("stateN").get()).getFloatBuffer().get(state);
                    System.arraycopy(samples, 512, context, 0, 64);
                    return ((OnnxTensor) result.get("output").get()).getFloatBuffer().get();
                }
            }
        }

        @Override
        public void close() throws Exception {
            session.close();
        }
    }

    public static void main(String[] args) throws Exception {
        File root = new File(args[0]);
        int[] lengths = {512, 512, 512, 511, 449, 448, 1, 0, 0, 33, 512, 520};
        float[] block = new float[520];
        int checks = 0;
        for (int pass = 0; pass < 2; pass++) {
            Random random = new Random(571423);
            SpeechModels.Vad vad = new SpeechModels.Vad(root);
            try (SpeechModels.Vad owned = vad;
                    Reference oracle = new Reference(root)) {
                for (int i = 0; i < 144; i++) {
                    int length = lengths[i % lengths.length];
                    for (int j = 0; j < block.length; j++) {
                        block[j] =
                                j >= length
                                        ? Float.NaN
                                        : i % 7 == 0 ? 0 : (random.nextFloat() - 0.5f) * 0.4f;
                    }
                    float expected = oracle.run(block, length);
                    float actual = owned.probability(block, length);
                    if (!Float.isFinite(actual)
                            || actual < 0
                            || actual > 1
                            || Float.floatToRawIntBits(actual) != Float.floatToRawIntBits(expected))
                        throw new AssertionError(
                                "VAD recurrence at window "
                                        + i
                                        + ": "
                                        + expected
                                        + " vs "
                                        + actual);
                    checks++;
                }
            }
            vad.close();
            try {
                vad.probability(block, 512);
                throw new AssertionError("VAD session remained open");
            } catch (IllegalStateException expected) {
            }
        }
        System.out.println(
                "PASS Silero VAD: "
                        + checks
                        + " exact recurrent scores, tail padding, session restart and close");
    }
}
