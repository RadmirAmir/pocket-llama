package dev.pocketllama.photo;

import java.nio.FloatBuffer;
import java.util.*;

/** DB components, convex hull, minimum-area boxes and bounded CTC decoding. */
public final class OcrGeometry {
    public static final class Box {
        public final double[] points;
        public final double width, height;
        public final float score;

        public Box(double[] p, double w, double h, float s) {
            points = p;
            width = w;
            height = h;
            score = s;
        }
    }

    public static final class Text {
        public final String text;
        public final float score;

        Text(String t, float s) {
            text = t;
            score = s;
        }
    }

    private OcrGeometry() {}

    public static Text decode(FloatBuffer data, int steps, int classes, List<String> alphabet) {
        if (classes != alphabet.size() + 2
                || steps < 1
                || data.remaining() != (long) steps * classes)
            throw new IllegalArgumentException("OCR: словарь не совпадает с моделью");
        StringBuilder text = new StringBuilder();
        float sum = 0;
        int count = 0, last = -1;
        int base = data.position();
        for (int t = 0; t < steps; t++) {
            int index = 0;
            float best = -Float.MAX_VALUE;
            for (int c = 0; c < classes; c++) {
                float value = data.get(base + t * classes + c);
                if (value > best) {
                    best = value;
                    index = c;
                }
            }
            if (index != 0 && index != last) {
                text.append(index == classes - 1 ? " " : alphabet.get(index - 1));
                sum += best;
                count++;
            }
            last = index;
        }
        return new Text(text.toString().trim(), count == 0 ? 0 : sum / count);
    }

    public static List<Box> detect(float[] map, int w, int h, int originalW, int originalH)
            throws InterruptedException {
        return detect(FloatBuffer.wrap(map), w, h, originalW, originalH);
    }

    static List<Box> detect(FloatBuffer map, int w, int h, int originalW, int originalH)
            throws InterruptedException {
        if (w < 1
                || h < 1
                || map.position() != 0
                || map.limit() != (long) w * h
                || map.limit() > 2560000) throw new IllegalArgumentException("Размер карты OCR");
        OcrComponents hull = new OcrComponents(map, w, h);
        ArrayList<Box> boxes = new ArrayList<>();
        while (hull.next()) {
            Box box = fit(hull, map, w, h, originalW, originalH);
            if (box != null) boxes.add(box);
            if (boxes.size() > 1000)
                throw new IllegalArgumentException("Больше 1000 строк. Разделите документ на фото");
        }
        order(boxes);
        return boxes;
    }

    static void order(List<Box> boxes) {
        double slope = rowSlope(boxes);
        boxes.sort(
                Comparator.comparingDouble((Box b) -> row(b, slope))
                        .thenComparingDouble(b -> b.points[0]));
        // Stable insertion within a row, without a non-transitive Comparator.
        for (int i = 1; i < boxes.size(); i++)
            for (int j = i; j > 0; j--) {
                Box a = boxes.get(j - 1), b = boxes.get(j);
                if (Math.abs(row(a, slope) - row(b, slope)) < Math.min(a.height, b.height) * .5
                        && a.points[0] > b.points[0]) Collections.swap(boxes, j, j - 1);
                else break;
            }
    }

    // Project only the sorting key. Crops, recognized glyphs, highlights and PDF
    // coordinates stay in the original frame. A skewed amount can otherwise sort
    // above its label, or between labels for two different rows.
    private static double row(Box box, double slope) {
        return box.points[1] - slope * box.points[0];
    }

    // A document must have at least three reliable lines agreeing to about
    // two degrees. Short codes, inconsistent edges and vertical labels do not
    // get a vote. Preserve upright ordering on sparse or mixed-angle pages.
    static double rowSlope(List<Box> boxes) {
        if (boxes.size() < 3) return 0;
        double[] estimates = new double[boxes.size()];
        int n = 0;
        for (Box box : boxes) {
            double[] p = box.points;
            double dx = p[2] - p[0];
            if (dx < 32 || dx < 2 * box.height) continue;
            double slope = (p[3] - p[1]) / dx;
            double span = p[4] - p[6];
            if (Math.abs(slope) > .35 || span <= 0 || Math.abs(slope - (p[5] - p[7]) / span) > .035)
                continue;
            estimates[n++] = slope;
        }
        if (n < 3) return 0;
        Arrays.sort(estimates, 0, n);
        double median = (estimates[(n - 1) / 2] + estimates[n / 2]) * .5;
        if (Math.abs(median) < .01) return 0;
        int support = 0;
        for (int i = 0; i < n; i++) if (Math.abs(estimates[i] - median) <= .035) support++;
        return support >= 3 && 3 * support >= 2 * n ? median : 0;
    }

    private static Box fit(
            OcrComponents hull, FloatBuffer map, int w, int h, int originalW, int originalH)
            throws InterruptedException {
        double best = Double.MAX_VALUE, bux = 1, buy = 0, minU = 0, maxU = 0, minV = 0, maxV = 0;
        for (int i = 0; i < hull.size; i++) {
            int j = (i + 1) % hull.size;
            double dx = hull.x[j] - hull.x[i],
                    dy = hull.y[j] - hull.y[i],
                    length = Math.hypot(dx, dy);
            if (length == 0) continue;
            double ux = dx / length,
                    uy = dy / length,
                    loU = Double.MAX_VALUE,
                    hiU = -loU,
                    loV = loU,
                    hiV = -loU;
            for (int k = 0; k < hull.size; k++) {
                double u = hull.x[k] * ux + hull.y[k] * uy, v = -hull.x[k] * uy + hull.y[k] * ux;
                loU = Math.min(loU, u);
                hiU = Math.max(hiU, u);
                loV = Math.min(loV, v);
                hiV = Math.max(hiV, v);
            }
            double area = (hiU - loU) * (hiV - loV);
            if (area < best) {
                best = area;
                bux = ux;
                buy = uy;
                minU = loU;
                maxU = hiU;
                minV = loV;
                maxV = hiV;
            }
        }
        double rw = maxU - minU, rh = maxV - minV;
        if (Math.min(rw, rh) < 2 || best < 6) return null;
        double cx = (minU + maxU) / 2 * bux - (minV + maxV) / 2 * buy,
                cy = (minU + maxU) / 2 * buy + (minV + maxV) / 2 * bux;
        // Score the unexpanded rectangle, not only the positive component pixels.
        double sum = 0;
        int n = 0;
        boolean aligned = bux == 0 || buy == 0;
        for (int y = hull.top; y <= hull.bottom; y++) {
            if ((y & 31) == 0 && Thread.currentThread().isInterrupted())
                throw new InterruptedException();
            for (int x = hull.left; x <= hull.right; x++) {
                if (!aligned) {
                    double u = x * bux + y * buy, v = -x * buy + y * bux;
                    if (u < minU || u > maxU || v < minV || v > maxV) continue;
                }
                sum += map.get(y * w + x);
                n++;
            }
        }
        float score = (float) (sum / Math.max(1, n));
        if (!Float.isFinite(score) || score < .4f) return null;
        double expand = best * 1.4 / (2 * (rw + rh));
        rw += 2 * expand;
        rh += 2 * expand;
        // Orient long text axis left-to-right; vertical lines are read top-to-bottom.
        double ux = bux, uy = buy;
        if (rh > rw) {
            double t = rw;
            rw = rh;
            rh = t;
            ux = -buy;
            uy = bux;
        }
        if (Math.abs(ux) >= Math.abs(uy) ? ux < 0 : uy < 0) {
            ux = -ux;
            uy = -uy;
        }
        double vx = -uy, vy = ux, sx = (double) originalW / w, sy = (double) originalH / h;
        double[] points = new double[8];
        int[] signs = {-1, -1, 1, -1, 1, 1, -1, 1};
        for (int k = 0; k < 4; k++) {
            points[k * 2] =
                    Math.max(
                            0,
                            Math.min(
                                    originalW - 1,
                                    (cx
                                                    + signs[k * 2] * rw / 2 * ux
                                                    + signs[k * 2 + 1] * rh / 2 * vx)
                                            * sx));
            points[k * 2 + 1] =
                    Math.max(
                            0,
                            Math.min(
                                    originalH - 1,
                                    (cy
                                                    + signs[k * 2] * rw / 2 * uy
                                                    + signs[k * 2 + 1] * rh / 2 * vy)
                                            * sy));
        }
        double bw = Math.hypot(points[2] - points[0], points[3] - points[1]),
                bh = Math.hypot(points[6] - points[0], points[7] - points[1]);
        return bw > 3 && bh > 3 ? new Box(points, bw, bh, score) : null;
    }
}
