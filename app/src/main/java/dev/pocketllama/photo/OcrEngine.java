package dev.pocketllama.photo;

import ai.onnxruntime.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/** A document owns one pair of lazily opened CPU sessions. Pages run sequentially. */
public final class OcrEngine implements AutoCloseable {
    public interface Progress {void step(int done,int total,List<Line> lines)throws Exception;}
    public static final class Line {public final String text;public final float score;public final double[] box;public Line(String text,float score,double[] box){this.text=text;this.score=score;this.box=box;}}
    private final OrtEnvironment env=OrtEnvironment.getEnvironment();private final File models;
    private volatile OrtSession.RunOptions running;
    private OrtSession detector, recognizer;
    private List<String> alphabet;
    private FloatBuffer input;
    private final OcrBatchPolicy batches;
    private volatile boolean cancelled;
    public OcrEngine(File models) { this(models, OcrBatchPolicy.Mode.AUTO); }
    OcrEngine(File models, OcrBatchPolicy.Mode mode) {
        this.models = models;
        batches = new OcrBatchPolicy(mode);
    }
    public void cancel(){cancelled=true;OrtSession.RunOptions r=running;if(r!=null)try{r.setTerminate(true);}catch(Exception ignored){}}
    private OrtSession session(String name)throws Exception {
        try(OrtSession.SessionOptions o=new OrtSession.SessionOptions()){
            o.setIntraOpNumThreads(2);o.setInterOpNumThreads(1);o.setCPUArenaAllocator(false);o.setMemoryPatternOptimization(false);
            o.addConfigEntry("session.intra_op.allow_spinning","0");o.addConfigEntry("session.inter_op.allow_spinning","0");return env.createSession(new File(models,name).getPath(),o);
        }
    }
    private void check() throws InterruptedException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedException();
    }

    private OrtSession.Result run(OrtSession s, OnnxTensor tensor) throws Exception {
        try (OrtSession.RunOptions options = new OrtSession.RunOptions()) {
            running = options;
            check();
            return s.run(Collections.singletonMap(s.getInputNames().iterator().next(), tensor), options);
        } finally { running = null; }
    }

    // Only one tensor is alive at a time. Reuse the direct buffer for both models.
    private FloatBuffer input(int floats) {
        if (input == null || input.capacity() < floats)
            input = ByteBuffer.allocateDirect(floats * Float.BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer();
        input.clear();
        input.limit(floats);
        return input;
    }

    private List<OcrGeometry.Box> detect(OcrRaster image) throws Exception {
        double ratio = Math.min(1, 1280. / Math.max(image.width, image.height));
        int w = Math.max(32, (int)Math.round(image.width * ratio / 32)*32);
        int h = Math.max(32, (int)Math.round(image.height * ratio / 32)*32);
        if (detector == null) detector = session("det.onnx");
        FloatBuffer data = input(3*w*h);
        image.detector(data, w, h);
        try (OnnxTensor tensor = OnnxTensor.createTensor(env, data, new long[]{1,3,h,w});
             OrtSession.Result result = run(detector, tensor)) {
            OnnxTensor output = (OnnxTensor)result.get(0);
            long[] shape = output.getInfo().getShape();
            if (shape.length!=4 || shape[0]!=1 || shape[1]!=1 || shape[2]!=h || shape[3]!=w)
                throw new IOException("Неизвестный выход детектора OCR");
            FloatBuffer values = output.getFloatBuffer();
            // ORT returns a fresh heap buffer for FP32. Use that array directly.
            float[] map;
            if (values.hasArray() && values.arrayOffset()==0 && values.array().length==w*h)
                map = values.array();
            else {
                map = new float[w*h];
                values.get(map);
            }
            return OcrGeometry.detect(map, w, h, image.width, image.height);
        }
    }

    private static int width(OcrGeometry.Box box) {
        return Math.max(1, (int)Math.ceil(48*box.width/box.height));
    }

    private static int padded(int width) {
        return Math.max(320, ((width+7)/8)*8);
    }

    // Group adjacent equal-width inputs only. The width budget caps activation
    // memory, keeps padding identical to batch 1 and preserves reading order.
    static int batchSize(List<OcrGeometry.Box> boxes, int first, int stride) {
        int count = 1;
        while (count < 4 && (count+1)*stride <= 1280 && first+count < boxes.size()
                && padded(width(boxes.get(first+count))) == stride) count++;
        return count;
    }

    private List<Line> readLines(OcrRaster image, List<OcrGeometry.Box> boxes,
                                 int first, int count, int stride) throws Exception {
        FloatBuffer data = input(count*3*48*stride);
        for (int i=0; i<count; i++) {
            check();
            OcrGeometry.Box box = boxes.get(first+i);
            image.recognizer(data, i, box, width(box), stride);
        }
        ArrayList<Line> lines = new ArrayList<>(count);
        try (OnnxTensor tensor = OnnxTensor.createTensor(env, data, new long[]{count,3,48,stride});
             OrtSession.Result result = run(recognizer, tensor)) {
            OnnxTensor output = (OnnxTensor)result.get(0);
            long[] shape = output.getInfo().getShape();
            if (shape.length!=3 || shape[0]!=count || shape[1]<1 || shape[2]!=alphabet.size()+2)
                throw new IOException("Неизвестный выход распознавания OCR");
            FloatBuffer values = output.getFloatBuffer();
            int size = Math.toIntExact(shape[1]*shape[2]);
            for (int i=0; i<count; i++) {
                FloatBuffer row = values.slice();
                row.limit(size);
                OcrGeometry.Text text = OcrGeometry.decode(row, (int)shape[1], (int)shape[2], alphabet);
                values.position(values.position()+size);
                if (!text.text.isEmpty())
                    lines.add(new Line(text.text, text.score, boxes.get(first+i).points));
            }
        }
        return lines;
    }

    public List<Line> recognize(OcrRaster image, Progress progress) throws Exception {
        check();
        List<OcrGeometry.Box> boxes = detect(image);
        ArrayList<Line> lines = new ArrayList<>();
        progress.step(0, boxes.size(), lines);
        if (boxes.isEmpty()) return lines;
        if (alphabet == null) alphabet = Files.readAllLines(new File(models, "characters.txt").toPath(), StandardCharsets.UTF_8);
        if (recognizer == null) recognizer = session("rec.onnx");
        for (int first=0; first<boxes.size();) {
            int width = width(boxes.get(first));
            if (width > 3200) throw new IOException("Слишком длинная строка. Снимите участок крупнее");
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

    @Override public void close() throws OrtException {
        input = null;
        try { if (recognizer != null) recognizer.close(); }
        finally { if (detector != null) detector.close(); }
    }
}
