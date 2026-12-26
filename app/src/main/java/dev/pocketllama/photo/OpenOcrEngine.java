package dev.pocketllama.photo;

import static dev.pocketllama.photo.OpenOcrGeometry.*;

import ai.onnxruntime.*;

import org.json.*;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/**
 * Pinned OpenOCRv2-CPU 0.1.0 CTC INT8 graphs. CPU only, sequential pages and one crop at a time.
 */
final class OpenOcrEngine implements AutoCloseable {
    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final File root;
    private final String[] alphabet = new String[CLASSES];
    private final float[] basis = new float[14 * 28];
    private final FloatBuffer buffer =
            ByteBuffer.allocateDirect(3 * SIDE * SIDE * Float.BYTES)
                    .order(ByteOrder.nativeOrder())
                    .asFloatBuffer();
    private OrtSession detector, recognizer;
    private OrtSession.RunOptions options;
    private volatile boolean cancelled;

    OpenOcrEngine(File root) throws Exception {
        this.root = root;
        byte[] aux = Files.readAllBytes(new File(root, "ctc/aux.safetensors").toPath());
        ByteBuffer file = ByteBuffer.wrap(aux).order(ByteOrder.LITTLE_ENDIAN);
        // This SHA-verified release contains a single contiguous [14,28] FP32 contour basis.
        if (aux.length != 1648 || file.getLong() != 72)
            throw new IOException("Неизвестная версия OpenOCRv2");
        file.position(80);
        file.asFloatBuffer().get(basis);
        byte[] bytes = Files.readAllBytes(new File(root, "ctc/preprocess.json").toPath());
        JSONObject meta = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        JSONArray characters = meta.getJSONArray("characters");
        if (characters.length() != CLASSES
                || meta.getJSONObject("decode_config").getInt("stride") != 4)
            throw new IOException("Неизвестная версия OpenOCRv2");
        for (int i = 0; i < CLASSES; i++) alphabet[i] = characters.getString(i);
    }

    private OrtSession session(String path) throws OrtException {
        try (OrtSession.SessionOptions settings = new OrtSession.SessionOptions()) {
            settings.setIntraOpNumThreads(2);
            settings.setInterOpNumThreads(1);
            settings.setCPUArenaAllocator(false);
            settings.setMemoryPatternOptimization(false);
            settings.addConfigEntry("session.intra_op.allow_spinning", "0");
            return env.createSession(new File(root, path).getPath(), settings);
        }
    }

    synchronized void cancel() {
        cancelled = true;
        if (options != null)
            try {
                options.setTerminate(true);
            } catch (OrtException ignored) {
                // The Java loop also checks cancellation and the interrupt flag.
            }
    }

    private void check() throws InterruptedException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedException();
    }

    private synchronized OrtSession.RunOptions runOptions() throws Exception {
        check();
        if (options == null) options = new OrtSession.RunOptions();
        return options;
    }

    private static FloatBuffer output(OrtSession.Result result, String name, int channels)
            throws Exception {
        OnnxTensor tensor = (OnnxTensor) result.get(name).orElseThrow(IOException::new);
        if (!Arrays.equals(tensor.getInfo().getShape(), new long[] {1, channels, GRID, GRID}))
            throw new IOException("Неизвестный выход детектора OCR");
        return tensor.getFloatBuffer();
    }

    private List<OcrGeometry.Box> boxes(OcrRaster page) throws Exception {
        if (detector == null) detector = session("detector/int8.onnx");
        buffer.clear();
        int[] size = letterbox(page, buffer);
        try (OnnxTensor input =
                        OnnxTensor.createTensor(env, buffer, new long[] {1, 3, SIDE, SIDE});
                OrtSession.Result result =
                        detector.run(Collections.singletonMap("images", input), runOptions())) {
            check();
            return detect(
                    page,
                    size[0],
                    size[1],
                    output(result, "dense_logits", 1),
                    output(result, "sparse_logits", 1),
                    output(result, "sparse_coefficients", 14),
                    basis);
        }
    }

    private OcrGeometry.Text line(OcrRaster page, OcrGeometry.Box box) throws Exception {
        if (recognizer == null) recognizer = session("ctc/int8/recognizer.onnx");
        // Borrow two non-overlapping slices of the detector canvas, avoiding a 12 MiB
        // logits allocation and a Java copy on every long line.
        buffer.clear();
        int width = crop(page, box, buffer), steps = width / 4;
        int size = 3 * 32 * width;
        FloatBuffer input = buffer.slice();
        input.limit(size);
        buffer.position(size);
        FloatBuffer logits = buffer.slice();
        logits.limit(steps * CLASSES);
        try (OnnxTensor image = OnnxTensor.createTensor(env, input, new long[] {1, 3, 32, width});
                OnnxTensor target =
                        OnnxTensor.createTensor(env, logits, new long[] {1, steps, CLASSES});
                OrtSession.Result result =
                        recognizer.run(
                                Collections.singletonMap("images", image),
                                Collections.emptySet(),
                                Collections.singletonMap("logits", target),
                                runOptions())) {
            if (result.get(0) != target)
                throw new IOException("Неизвестный выход распознавания OCR");
            check();
            return decode(logits, alphabet);
        }
    }

    List<OcrEngine.Line> recognize(OcrRaster page, OcrEngine.Progress progress) throws Exception {
        check();
        try {
            List<OcrGeometry.Box> boxes = boxes(page);
            List<OcrEngine.Line> lines = new ArrayList<>();
            progress.step(0, boxes.size(), lines);
            int done = 0;
            for (OcrGeometry.Box box : boxes) {
                check();
                OcrGeometry.Text row = line(page, box);
                if (row.score >= .60f && !row.text.isEmpty())
                    lines.add(new OcrEngine.Line(row.text, row.score, box.points));
                progress.step(++done, boxes.size(), lines);
            }
            return lines;
        } catch (OrtException unavailable) {
            check();
            throw new IOException(
                    "OpenOCRv2 недоступен. Выберите встроенный PaddleOCR.", unavailable);
        }
    }

    @Override
    public synchronized void close() throws OrtException {
        cancelled = true;
        OrtSession.RunOptions pending = options;
        options = null;
        try (OrtSession det = detector;
                OrtSession rec = recognizer;
                OrtSession.RunOptions run = pending) {
            detector = recognizer = null;
        }
    }
}
