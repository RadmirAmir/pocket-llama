package dev.pocketllama.photo;

import ai.onnxruntime.*;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/** A document owns one pair of lazily opened CPU sessions. Pages run sequentially. */
public final class OcrEngine implements AutoCloseable {
    public interface Progress {
        void step(int done, int total, List<Line> lines) throws Exception;
    }

    public static final class Line {
        public final String text;
        public final float score;
        public final double[] box;

        public Line(String text, float score, double[] box) {
            this.text = text;
            this.score = score;
            this.box = box;
        }
    }

    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final File models;
    // The worker owns tensors and sessions. Only cancel() runs on a second thread.
    private final Object termination = new Object();
    private OrtSession.RunOptions options;
    private OrtSession detector, recognizer;
    private List<String> alphabet;
    private FloatBuffer input, output;
    private final Map<Integer, Integer> stepsByStride = new HashMap<>();
    private boolean closed;
    private final OcrBatchPolicy batches;
    private volatile boolean cancelled;

    public OcrEngine(File models) {
        this(models, OcrBatchPolicy.Mode.AUTO);
    }

    OcrEngine(File models, OcrBatchPolicy.Mode mode) {
        this.models = models;
        batches = new OcrBatchPolicy(mode);
    }

    public void cancel() {
        cancelled = true;
        // RunOptions.close() and setTerminate() both use the same native handle.
        synchronized (termination) {
            if (options != null)
                try {
                    options.setTerminate(true);
                } catch (OrtException ignored) {
                }
        }
    }

    private OrtSession session(String name) throws Exception {
        try (OrtSession.SessionOptions o = new OrtSession.SessionOptions()) {
            o.setIntraOpNumThreads(2);
            o.setInterOpNumThreads(1);
            o.setCPUArenaAllocator(false);
            o.setMemoryPatternOptimization(false);
            o.addConfigEntry("session.intra_op.allow_spinning", "0");
            o.addConfigEntry("session.inter_op.allow_spinning", "0");
            return env.createSession(new File(models, name).getPath(), o);
        }
    }

    private void check() throws InterruptedException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedException();
    }

    private OrtSession.Result run(OrtSession session, OnnxTensor tensor, OnnxTensor target)
            throws Exception {
        synchronized (termination) {
            check();
            if (options == null) options = new OrtSession.RunOptions();
        }
        Map<String, OnnxTensor> inputs =
                Collections.singletonMap(session.getInputNames().iterator().next(), tensor);
        try {
            if (target == null) return session.run(inputs, options);
            String name = session.getOutputNames().iterator().next();
            return session.run(
                    inputs,
                    Collections.emptySet(),
                    Collections.singletonMap(name, target),
                    options);
        } catch (OrtException failure) {
            check();
            throw failure;
        }
    }

    // CPU tensors borrow these buffers until both the result and its tensors close.
    // Input and output are distinct and shared between the two sequential graphs.
    private static FloatBuffer resize(FloatBuffer data, int floats) {
        if (data == null || data.capacity() < floats)
            data =
                    ByteBuffer.allocateDirect(Math.multiplyExact(floats, Float.BYTES))
                            .order(ByteOrder.nativeOrder())
                            .asFloatBuffer();
        data.clear();
        data.limit(floats);
        return data;
    }

    private List<OcrGeometry.Box> detect(OcrRaster image) throws Exception {
        double ratio = Math.min(1, 1280. / Math.max(image.width, image.height));
        int w = Math.max(32, (int) Math.round(image.width * ratio / 32) * 32);
        int h = Math.max(32, (int) Math.round(image.height * ratio / 32) * 32);
        if (detector == null) detector = session("det.onnx");
        input = resize(input, 3 * w * h);
        output = resize(output, w * h);
        image.detector(input, w, h);
        // Detector output is always [1,1,h,w]. With a caller-owned tensor a
        // shape mismatch fails the run before any map can be consumed.
        try (OnnxTensor tensor = OnnxTensor.createTensor(env, input, new long[] {1, 3, h, w});
                OnnxTensor map = OnnxTensor.createTensor(env, output, new long[] {1, 1, h, w});
                OrtSession.Result result = run(detector, tensor, map)) {
            check();
            if (result.get(0) != map) throw new IOException("Неизвестный выход детектора OCR");
        }
        return OcrGeometry.detect(output, w, h, image.width, image.height);
    }

    // Keep the whole quadrilateral. The sampler maps both ends of a very
    // long line into the graph's 3200-column limit without dropping the page.
    static int width(OcrGeometry.Box box) {
        return Math.min(3200, Math.max(1, (int) Math.ceil(48 * box.width / box.height)));
    }

    private static int padded(int width) {
        return Math.max(320, ((width + 7) / 8) * 8);
    }

    // Group adjacent equal-width inputs only. The width budget caps activation
    // memory, keeps padding identical to batch 1 and preserves reading order.
    static int batchSize(List<OcrGeometry.Box> boxes, int first, int stride) {
        int count = 1;
        while (count < 4
                && (count + 1) * stride <= 1280
                && first + count < boxes.size()
                && padded(width(boxes.get(first + count))) == stride) count++;
        return count;
    }

    private List<Line> readLines(
            OcrRaster image, List<OcrGeometry.Box> boxes, int first, int count, int stride)
            throws Exception {
        input = resize(input, count * 3 * 48 * stride);
        for (int i = 0; i < count; i++) {
            check();
            OcrGeometry.Box box = boxes.get(first + i);
            image.recognizer(input, i, box, width(box), stride);
        }
        ArrayList<Line> lines = new ArrayList<>(count);
        // A line's step count comes from the loaded graph. Learn it once per
        // width, without assuming that new recognition models downsample by 8.
        int classes = alphabet.size() + 2;
        Integer steps = stepsByStride.get(stride);
        if (steps != null) output = resize(output, Math.multiplyExact(steps, classes * count));
        try (OnnxTensor tensor =
                        OnnxTensor.createTensor(env, input, new long[] {count, 3, 48, stride});
                OnnxTensor pinned =
                        steps == null
                                ? null
                                : OnnxTensor.createTensor(
                                        env, output, new long[] {count, steps, classes});
                OrtSession.Result result = run(recognizer, tensor, pinned)) {
            check();
            OnnxTensor scores = (OnnxTensor) result.get(0);
            FloatBuffer values;
            if (pinned == null) {
                long[] shape = scores.getInfo().getShape();
                if (shape.length != 3 || shape[0] != count || shape[1] < 1 || shape[2] != classes)
                    throw new IOException("Неизвестный выход распознавания OCR");
                steps = Math.toIntExact(shape[1]);
                stepsByStride.put(stride, steps);
                values = scores.getFloatBuffer();
            } else {
                if (scores != pinned) throw new IOException("Неизвестный выход распознавания OCR");
                values = output;
            }
            int size = Math.multiplyExact(steps, classes);
            for (int i = 0; i < count; i++) {
                FloatBuffer row = values.slice();
                row.limit(size);
                OcrGeometry.Text text = OcrGeometry.decode(row, steps, classes, alphabet);
                values.position(values.position() + size);
                if (!text.text.isEmpty())
                    lines.add(new Line(text.text, text.score, boxes.get(first + i).points));
            }
        }
        return lines;
    }

    public synchronized List<Line> recognize(OcrRaster image, Progress progress) throws Exception {
        check();
        List<OcrGeometry.Box> boxes = detect(image);
        ArrayList<Line> lines = new ArrayList<>();
        check();
        progress.step(0, boxes.size(), lines);
        check();
        if (boxes.isEmpty()) return lines;
        if (alphabet == null)
            alphabet =
                    Files.readAllLines(
                            new File(models, "characters.txt").toPath(), StandardCharsets.UTF_8);
        if (recognizer == null) recognizer = session("rec.onnx");
        for (int first = 0; first < boxes.size(); ) {
            check();
            int width = width(boxes.get(first));
            int stride = padded(width);
            int count = batches.choose(batchSize(boxes, first, stride), stride);
            try {
                long start = System.nanoTime();
                List<Line> batch = readLines(image, boxes, first, count, stride);
                check();
                batches.record(count, stride, System.nanoTime() - start);
                lines.addAll(batch);
            } catch (OrtException | IOException failure) {
                check();
                if (count == 1) throw failure;
                // Some providers only accept batch 1. Retry before committing any row.
                batches.unsupported();
                continue;
            }
            first += count;
            progress.step(first, boxes.size(), lines);
        }
        return lines;
    }

    @Override
    public synchronized void close() throws OrtException {
        if (closed) return;
        closed = true;
        cancelled = true;
        synchronized (termination) {
            if (options != null) options.close();
            options = null;
        }
        input = output = null;
        try {
            if (recognizer != null) recognizer.close();
        } finally {
            if (detector != null) detector.close();
        }
    }
}
