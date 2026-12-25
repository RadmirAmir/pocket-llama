package dev.pocketllama.photo;

import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** Pure Java regression tests, including a page with more than 800,000 boundary pixels. */
public final class OcrGeometryTests {
    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    // Independent 4x4 flood: expand by one pixel in each direction until stable.
    private static int connected(int bits) {
        int group = Integer.lowestOneBit(bits);
        for (; ; ) {
            int next =
                    bits
                            & (group
                                    | (group & 0x7777) << 1
                                    | (group & 0xeeee) >>> 1
                                    | group << 4
                                    | group >>> 4);
            if (next == group) return group;
            group = next;
        }
    }

    private static int cross(int a, int b, int c) {
        int x = a / 4, y = a % 4;
        return (b / 4 - x) * (c % 4 - y) - (b % 4 - y) * (c / 4 - x);
    }

    // Scan every pixel in (x,y) order, without reducing to column extrema.
    private static int expected(int pixels, int[] hull) {
        int size = 0;
        for (int pass = 0; pass < 2; pass++) {
            int floor = size + 1;
            for (int i = 0; i < 16; i++) {
                int p = pass == 0 ? i : 15 - i;
                if ((pixels & (1 << (p % 4 * 4 + p / 4))) == 0) continue;
                if (pass == 1 && p == hull[floor - 2]) continue;
                while (size >= (pass == 0 ? 2 : floor)
                        && cross(hull[size - 2], hull[size - 1], p) <= 0) size--;
                hull[size++] = p;
            }
        }
        return size - 1;
    }

    private static void exhaustive() throws Exception {
        float[] map = new float[16];
        int[] hull = new int[32];
        for (int bits = 0; bits < 65536; bits++) {
            for (int i = 0; i < 16; i++) map[i] = (bits >>> i) & 1;
            OcrComponents actual = new OcrComponents(FloatBuffer.wrap(map), 4, 4);
            int pending = bits;
            while (pending != 0) {
                int group = connected(pending);
                pending ^= group;
                if (Integer.bitCount(group) < 5) continue;
                int count = expected(group, hull);
                check(actual.next() && actual.size == count, "missing hull or wrong vertex count");
                for (int i = 0; i < count; i++)
                    check(actual.x[i] * 4 + actual.y[i] == hull[i], "hull order");
            }
            check(!actual.next(), "unexpected component");
        }
    }

    private static void geometry() throws Exception {
        int w = 1280, h = 1280;
        float[] map = new float[w * h];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) map[y * w + x] = (x % 2 != 0 && y % 2 != 0) ? 0 : 1;
        List<OcrGeometry.Box> boxes = OcrGeometry.detect(map, w, h, w, h);
        check(boxes.size() == 1, "region with holes");
        OcrGeometry.Box full = boxes.get(0);
        check(
                full.score == .75f && full.width == w - 1 && full.height == h - 1,
                "clipping or score");
        check(
                Arrays.equals(full.points, new double[] {0, 0, w - 1, 0, w - 1, h - 1, 0, h - 1}),
                "box order");
        Arrays.fill(map, 0);
        check(OcrGeometry.detect(map, w, h, w, h).isEmpty(), "blank page");
        for (int i = 0; i < 200; i += 2) for (int j = 0; j < 200; j += 2) map[i * w + j] = 1;
        try {
            OcrGeometry.detect(map, w, h, w, h);
            throw new AssertionError("region budget");
        } catch (IllegalArgumentException expected) {
        }
        Thread.currentThread().interrupt();
        try {
            OcrGeometry.detect(map, w, h, w, h);
            throw new AssertionError("interrupt");
        } catch (InterruptedException expected) {
        } finally {
            Thread.interrupted();
        }
        OcrGeometry.Text text =
                OcrGeometry.decode(
                        FloatBuffer.wrap(
                                new float[] {
                                    0, 1, 0, 0, 0, 1, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0,
                                    0, 1, 0
                                }),
                        6,
                        4,
                        Arrays.asList("Я", "B"));
        check(text.text.equals("ЯЯ B") && text.score == 1, "CTC repeat, blank, space");
    }

    private static OcrGeometry.Box slope(double width, double angle) {
        double y = width * angle;
        return new OcrGeometry.Box(
                new double[] {0, 0, width, y, width, y + 20, 0, 20}, width, 20, 1);
    }

    private static void slopeConsensus() {
        OcrGeometry.Box up = slope(80, -.125), down = slope(80, .125);
        check(OcrGeometry.rowSlope(Arrays.asList(up, up)) == 0, "two lines are ambiguous");
        check(OcrGeometry.rowSlope(Arrays.asList(up, up, down, down)) == 0, "mixed angles");
        check(OcrGeometry.rowSlope(Arrays.asList(up, up, down)) == 0, "two votes of three");
        check(OcrGeometry.rowSlope(Arrays.asList(up, up, up, down)) == -.125, "reject outlier");
        check(OcrGeometry.rowSlope(Arrays.asList(up, up, slope(35, -.125))) == 0, "short number");
        OcrGeometry.Box clipped = slope(80, -.125);
        clipped.points[5] = 20;
        check(OcrGeometry.rowSlope(Arrays.asList(up, up, clipped)) == 0, "inconsistent lower edge");
        OcrGeometry.Box tall = slope(80, 1.5), flat = slope(80, .002);
        check(OcrGeometry.rowSlope(Arrays.asList(tall, tall, tall)) == 0, "steep text");
        check(OcrGeometry.rowSlope(Arrays.asList(flat, flat, flat)) == 0, "upright with noise");
    }

    private static void forms() throws Exception {
        int width = 1024, height = 800;
        for (int tilt : new int[] {-185, -115, -55, 0, 55, 115, 185}) {
            float[] map = new float[width * height];
            for (int row = 0; row < 6; row++) {
                for (int col : new int[] {60, 790}) {
                    for (int x = col; x < col + (col == 60 ? 280 : 70); x++) {
                        int start = 160 + row * 90 + (x - 500) * tilt / 1000;
                        for (int y = start; y < start + 24; y++) map[y * width + x] = .96f;
                    }
                }
            }
            List<OcrGeometry.Box> boxes = OcrGeometry.detect(map, width, height, width, height);
            check(boxes.size() == 12, "detected label/value boxes " + tilt);
            for (int i = 0; i < boxes.size(); i++) {
                double[] p = boxes.get(i).points;
                check((p[0] > 500) == (i % 2 == 1), "field order " + i + " tilt=" + tilt);
                double x = (p[0] + p[4]) / 2, y = (p[1] + p[5]) / 2;
                check(
                        Math.abs(y - (x - 500) * tilt / 1000 - (172 + (i / 2) * 90)) < 2,
                        "label is paired with the value from its own row " + i + " tilt=" + tilt);
            }
        }
    }

    private static int channel(OcrRaster image, int x, int y, int shift) {
        return (image.pixels[image.width * y + x] >>> shift) & 255;
    }

    private static void raster() throws Exception {
        Random random = new Random(77);
        for (int[] size :
                new int[][] {
                    {1, 1, 32, 32},
                    {96, 128, 96, 128},
                    {91, 67, 96, 64},
                    {105, 91, 64, 32},
                    {32, 64, 64, 64}
                }) {
            int w = size[2], h = size[3], plane = w * h;
            OcrRaster image =
                    new OcrRaster(size[0], size[1], random.ints(size[0] * size[1]).toArray());
            FloatBuffer out = FloatBuffer.allocate(3 * plane);
            image.detector(out, w, h);
            check(out.position() == 0, "buffer position");
            double[] means = {.485, .456, .406}, divisors = {.229, .224, .225};
            for (int i = 0; i < plane; i++) {
                double x =
                        Math.max(0, Math.min(image.width - 1, (i % w + .5) * image.width / w - .5));
                double y =
                        Math.max(
                                0,
                                Math.min(image.height - 1, (i / w + .5) * image.height / h - .5));
                int l = (int) x, r = (int) Math.ceil(x), t = (int) y, b = (int) Math.ceil(y);
                double fx = x - l, fy = y - t;
                for (int c = 0; c < 3; c++) {
                    double top =
                            channel(image, l, t, 8 * c) * (1 - fx)
                                    + channel(image, r, t, 8 * c) * fx;
                    double bottom =
                            channel(image, l, b, 8 * c) * (1 - fx)
                                    + channel(image, r, b, 8 * c) * fx;
                    float v = (float) (top * (1 - fy) + bottom * fy);
                    check(
                            out.get(i + c * plane) == (float) ((v / 255. - means[c]) / divisors[c]),
                            "detector BGR");
                }
            }
        }
    }

    public static void main(String[] args) throws Exception {
        exhaustive();
        geometry();
        slopeConsensus();
        forms();
        raster();
        System.out.println(
                "PASS: 65536 component maps, 1280x1280 page, geometry limits, skewed forms, CTC and"
                    + " exact BGR");
    }
}
