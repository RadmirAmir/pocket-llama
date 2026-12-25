import dev.pocketllama.photo.*;

import java.io.*;
import java.nio.*;
import java.nio.file.Files;
import java.util.*;

public final class OcrBench {
    static int digest(List<OcrGeometry.Box> boxes) {
        int v = 1;
        for (OcrGeometry.Box b : boxes) {
            v = v * 31 + Arrays.hashCode(b.points);
            v = v * 31 + Float.floatToIntBits(b.score);
            v = v * 31 + Double.hashCode(b.width);
            v = v * 31 + Double.hashCode(b.height);
        }
        return v;
    }

    static OcrRaster image(int width, int height) {
        Random r = new Random(914);
        int[] rgb = new int[width * height];
        for (int i = 0; i < rgb.length; i++) rgb[i] = r.nextInt();
        return new OcrRaster(width, height, rgb);
    }

    static void raster() throws Exception {
        int w = 1280, h = 960;
        FloatBuffer data =
                ByteBuffer.allocateDirect(w * h * 12)
                        .order(ByteOrder.nativeOrder())
                        .asFloatBuffer();
        for (OcrRaster image : new OcrRaster[] {image(w, h), image(2365, 1764)}) {
            String which = image.width == w ? "aligned" : "scaled";
            Bench.measure(
                    "ocr-raster-" + which,
                    4,
                    13,
                    1,
                    () -> {
                        OcrProbe.detector(image, data, w, h);
                        int v = 0;
                        for (int i = 0; i < data.limit(); i += 353)
                            v = v * 31 + Float.floatToIntBits(data.get(i));
                        return v;
                    });
            System.out.println(
                    "{\"checksum\":\""
                            + which
                            + " "
                            + Integer.toHexString(data.hashCode())
                            + "\"}");
        }
        OcrRaster image = image(1440, 1024);
        OcrGeometry.Box box =
                new OcrGeometry.Box(
                        new double[] {110, 230, 430, 220, 440, 273, 107, 288}, 321, 53, 1);
        Bench.measure(
                "ocr-line-320",
                15,
                21,
                25,
                () -> {
                    OcrProbe.recognizer(image, data, box, 291, 320);
                    int v = 0;
                    for (int i = 0; i < 320 * 48 * 3; i += 157)
                        v = v * 31 + Float.floatToIntBits(data.get(i));
                    return v;
                });
    }

    static void geometry() throws Exception {
        int w = 1280, h = 960;
        float[] map = new float[w * h];
        Bench.measure("ocr-empty-map", 5, 13, 1, () -> digest(OcrGeometry.detect(map, w, h, w, h)));
        for (int y = 12; y < h - 20; y += 25)
            for (int dy = 0; dy < 15; dy++)
                for (int x = 80; x < w - 100; x++) map[(y + dy + x / 250) * w + x] = .89f;
        Bench.measure("ocr-38-rows", 4, 13, 1, () -> digest(OcrGeometry.detect(map, w, h, w, h)));
        // A single connected component with hundreds of thousands of boundary points.
        for (int i = 0; i < map.length; i++) map[i] = i / w % 3 == 1 && i % w % 3 == 1 ? 0 : .97f;
        Bench.measure("ocr-perforated", 2, 7, 1, () -> digest(OcrGeometry.detect(map, w, h, w, h)));
    }

    static long recognize(OcrEngine engine, OcrRaster page) throws Exception {
        List<OcrEngine.Line> lines = engine.recognize(page, (done, total, partial) -> {});
        if (lines.size() != 8) throw new AssertionError("Page size: " + lines.size());
        long hash = 0;
        for (OcrEngine.Line line : lines) {
            hash = 31 * hash + line.text.hashCode();
            hash = 31 * hash + Arrays.hashCode(line.box);
            hash = 31 * hash + Float.floatToIntBits(line.score);
        }
        return hash;
    }

    static OcrRaster read(File image) throws Exception {
        byte[] gray = Files.readAllBytes(image.toPath());
        int[] rgb = new int[gray.length];
        for (int i = 0; i < rgb.length; i++) rgb[i] = 0xff000000 | ((gray[i] & 255) * 0x010101);
        return new OcrRaster(1120, 720, rgb);
    }

    static void forms(String[] args) throws Exception {
        try (OcrEngine engine = OcrProbe.mode(new File(args[0]), "SINGLE")) {
            for (int i = 3; i < args.length; i++) {
                org.json.JSONArray fields = new org.json.JSONArray();
                for (OcrEngine.Line line :
                        engine.recognize(read(new File(args[i])), (d, t, p) -> {}))
                    fields.put(line.text);
                System.out.write((fields + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            System.out.flush();
        }
    }

    static void model(File dir, File image) throws Exception {
        OcrRaster page = read(image);
        for (String mode : new String[] {"SINGLE", "BATCH"}) {
            try (OcrEngine engine = OcrProbe.mode(dir, mode)) {
                Bench.measure("ocr-8-" + mode, 2, 7, 1, () -> recognize(engine, page));
            }
        }
    }

    public static void main(String[] args) throws Exception {
        String task = args[2];
        if (task.equals("f")) forms(args);
        if (task.contains("r")) raster();
        if (task.contains("g")) geometry();
        if (task.contains("m")) model(new File(args[0]), new File(args[1]));
    }
}
