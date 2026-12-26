import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtProvider;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;
import ai.onnxruntime.providers.NNAPIFlags;

import org.json.JSONObject;

import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;

/** Shell-only FASTDIAR Medium probe. No app context, microphone or private data. */
public final class AndroidAcceleratorProbe {
    private static final int SAMPLES = 5120, WARMUP = 3, PACKETS = 16;
    private static final double ATOL = 2e-4, RTOL = 2e-3;

    private static OrtSession.SessionOptions options(boolean nnapi) throws Exception {
        OrtSession.SessionOptions options = new OrtSession.SessionOptions();
        try {
            options.setIntraOpNumThreads(1);
            options.setInterOpNumThreads(1);
            options.setSymbolicDimensionValue("samples", SAMPLES);
            if (nnapi) options.addNnapi(EnumSet.of(NNAPIFlags.CPU_DISABLED));
            return options;
        } catch (Exception | LinkageError error) {
            options.close();
            throw error;
        }
    }

    private static OnnxTensor packet(OrtEnvironment env, Random rng, int index) throws Exception {
        FloatBuffer audio = FloatBuffer.allocate(SAMPLES);
        for (int i = 0; i < SAMPLES; i++) {
            double t = (index * SAMPLES + i) / 16000.0;
            double wave = Math.sin(2 * Math.PI * (150 * t + 17 * t * t));
            audio.put(i, (float) (0.15 * wave + 0.02 * (rng.nextDouble() - 0.5)));
        }
        return OnnxTensor.createTensor(env, audio, new long[] {1, SAMPLES});
    }

    /** Feed all 50 recurrent outputs into the next packet, including during warm-up. */
    private static float[][] stream(OrtEnvironment env, OrtSession session, int warmup, double[] ms)
            throws Exception {
        float[][] embeddings = new float[ms.length][];
        Random rng = new Random(20261226);
        Map<String, OnnxTensor> initial = new LinkedHashMap<>();
        Map<String, OnnxTensor> inputs = new LinkedHashMap<>();
        OrtSession.Result prior = null;
        try {
            for (String name : session.getInputNames()) {
                if (name.equals("audio")) continue;
                TensorInfo info = (TensorInfo) session.getInputInfo().get(name).getInfo();
                initial.put(
                        name,
                        OnnxTensor.createTensor(
                                env,
                                FloatBuffer.allocate(Math.toIntExact(info.getNumElements())),
                                info.getShape()));
            }
            if (initial.size() != 50) throw new IllegalStateException("Unexpected FASTDIAR states");
            for (int i = 0; i < warmup + ms.length; i++) {
                try (OnnxTensor audio = packet(env, rng, i)) {
                    inputs.put("audio", audio);
                    for (String name : initial.keySet()) {
                        inputs.put(
                                name,
                                prior == null
                                        ? initial.get(name)
                                        : (OnnxTensor) prior.get("out_" + name).get());
                    }
                    long start = System.nanoTime();
                    OrtSession.Result result = session.run(inputs);
                    long elapsed = System.nanoTime() - start;
                    if (prior != null) prior.close();
                    prior = result;
                    if (i < warmup) continue;
                    ms[i - warmup] = elapsed / 1e6;
                    OnnxTensor output = (OnnxTensor) result.get("embeddings").get();
                    if (!Arrays.equals(output.getInfo().getShape(), new long[] {4, 192})) {
                        throw new IllegalStateException("Unexpected embeddings dimensions");
                    }
                    embeddings[i - warmup] = new float[4 * 192];
                    output.getFloatBuffer().get(embeddings[i - warmup]);
                }
            }
        } finally {
            if (prior != null) prior.close();
            for (OnnxTensor tensor : initial.values()) tensor.close();
        }
        return embeddings;
    }

    private static float[][] benchmark(OrtEnvironment env, Path dir, boolean nnapi, JSONObject out)
            throws Exception {
        double[] ms = new double[PACKETS];
        float[][] values;
        try (OrtSession.SessionOptions opts = options(nnapi)) {
            long start = System.nanoTime();
            try (OrtSession session =
                    env.createSession(dir.resolve("encoder.onnx").toString(), opts)) {
                out.put("session_ms", (System.nanoTime() - start) / 1e6);
                values = stream(env, session, WARMUP, ms);
            }
        }
        Arrays.sort(ms);
        out.put("median_ms", (ms[PACKETS / 2 - 1] + ms[PACKETS / 2]) / 2);
        out.put("p95_ms", ms[(int) Math.ceil(0.95 * PACKETS) - 1]);
        return values;
    }

    // Profiling overhead is excluded from both timed sessions.
    private static void profile(OrtEnvironment env, Path dir, boolean nnapi, JSONObject out)
            throws Exception {
        String name = nnapi ? "nnapi" : "cpu";
        try (OrtSession.SessionOptions opts = options(nnapi)) {
            opts.enableProfiling(dir.resolve(name).toString());
            try (OrtSession session =
                    env.createSession(dir.resolve("encoder.onnx").toString(), opts)) {
                stream(env, session, 0, new double[2]);
                String source = session.endProfiling();
                if (source == null || source.isEmpty()) throw new IllegalStateException("No trace");
                Files.move(Paths.get(source), dir.resolve(name + "-profile.json"));
                out.put("profile", true);
            }
        } catch (Exception | LinkageError error) {
            out.put("profile_error", error.toString());
        }
    }

    private static JSONObject parity(float[][] cpu, float[][] candidate) throws Exception {
        int count = 0, errors = 0;
        double max = 0;
        for (int i = 0; i < cpu.length; i++) {
            for (int j = 0; j < cpu[i].length; j++) {
                count++;
                double ref = cpu[i][j], actual = candidate[i][j];
                if (!Double.isFinite(ref))
                    throw new IllegalStateException("Nonfinite CPU reference");
                if (!Double.isFinite(actual)) {
                    errors++;
                    continue;
                }
                double delta = Math.abs(ref - actual);
                max = Math.max(max, delta);
                if (delta > ATOL + RTOL * Math.abs(ref)) errors++;
            }
        }
        return new JSONObject()
                .put("passed", errors == 0)
                .put("atol", ATOL)
                .put("rtol", RTOL)
                .put("embedding_values", count)
                .put("mismatches", errors)
                .put("max_finite_abs_error", max);
    }

    public static void main(String[] args) throws Exception {
        Path dir = Paths.get(args[0]);
        OrtEnvironment env = OrtEnvironment.getEnvironment();
        JSONObject cpu = new JSONObject(), nnapi = new JSONObject();
        JSONObject report =
                new JSONObject()
                        .put("cpu", cpu)
                        .put("nnapi", nnapi)
                        .put("warmup_packets", WARMUP)
                        .put("timed_packets", PACKETS)
                        .put("packet_samples", SAMPLES)
                        .put("sample_rate", 16000)
                        .put("threads", 1);
        float[][] reference = benchmark(env, dir, false, cpu);
        boolean available = OrtEnvironment.getAvailableProviders().contains(OrtProvider.NNAPI);
        nnapi.put("available", available);
        if (available) {
            try {
                float[][] result = benchmark(env, dir, true, nnapi);
                report.put("parity", parity(reference, result));
                profile(env, dir, true, nnapi);
            } catch (Exception | LinkageError error) {
                nnapi.put("error", error.toString());
            }
        }
        profile(env, dir, false, cpu);
        System.out.println("FASTDIAR " + report);
    }
}
