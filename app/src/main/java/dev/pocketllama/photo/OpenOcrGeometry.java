// SPDX-License-Identifier: Apache-2.0
// Adapted from OpenOCRv2-CPU pages.py and recognition.py (36b196a). See notices/OpenOCRv2.txt.
// Java port uses direct buffers, one bilinear warp and the scanner's deskewed reading order.
package dev.pocketllama.photo;

import java.nio.FloatBuffer;
import java.util.*;

final class OpenOcrGeometry {
    static final int SIDE = 1600, GRID = SIDE / 4, PLANE = GRID * GRID, CLASSES = 19685;
    private static final int[] WIDTHS = {
        64, 64, 128, 128, 128, 256, 256, 256, 256, 256, 384, 384, 384, 512, 512, 512, 512, 512, 640,
        640
    };
    private static final float[] MEAN = {123.675f, 116.28f, 103.53f};
    private static final float[] STD = {58.395f, 57.12f, 57.375f};

    private OpenOcrGeometry() {}

    private static void sample(
            OcrRaster image,
            double x,
            double y,
            FloatBuffer out,
            int at,
            int plane,
            boolean detector) {
        x = Math.max(0, Math.min(image.width - 1, x));
        y = Math.max(0, Math.min(image.height - 1, y));
        int l = (int) x, r = Math.min(l + 1, image.width - 1);
        int t = (int) y * image.width, b = Math.min((int) y + 1, image.height - 1) * image.width;
        int[] p = image.pixels;
        for (int c = 0; c < 3; c++) {
            float v =
                    OcrRaster.interpolate(
                            p[t + l], p[t + r], p[b + l], p[b + r], x - l, y - (int) y, 16 - 8 * c);
            out.put(at + c * plane, detector ? (v - MEAN[c]) / STD[c] : v / 127.5f - 1);
        }
    }

    static int[] letterbox(OcrRaster image, FloatBuffer out) throws InterruptedException {
        double scale = (double) SIDE / Math.max(image.width, image.height);
        int w = Math.max(1, (int) Math.rint(image.width * scale));
        int h = Math.max(1, (int) Math.rint(image.height * scale));
        int plane = SIDE * SIDE;
        for (int y = 0; y < SIDE; y++) {
            if ((y & 31) == 0 && Thread.currentThread().isInterrupted())
                throw new InterruptedException();
            int active = y < h ? w : 0;
            for (int x = 0; x < active; x++)
                sample(
                        image,
                        (x + .5) * image.width / w - .5,
                        (y + .5) * image.height / h - .5,
                        out,
                        y * SIDE + x,
                        plane,
                        true);
            for (int c = 0; c < 3; c++)
                for (int x = active; x < SIDE; x++) out.put(c * plane + y * SIDE + x, 0);
        }
        return new int[] {w, h};
    }

    private static final class Candidate {
        final int index;
        final float score;
        double left = Double.MAX_VALUE, top = Double.MAX_VALUE;
        double right = -Double.MAX_VALUE, bottom = -Double.MAX_VALUE;
        final double[] points = new double[28];

        Candidate(int index, float score) {
            this.index = index;
            this.score = score;
        }

        void project(FloatBuffer coefficients, float[] basis) {
            for (int j = 0; j < 28; j++) {
                double value = j % 2 == 0 ? index % GRID : index / GRID;
                for (int k = 0; k < 14; k++)
                    value += coefficients.get(k * PLANE + index) * basis[k * 28 + j];
                points[j] = value * 4;
                if (j % 2 == 0) {
                    left = Math.min(left, points[j]);
                    right = Math.max(right, points[j]);
                } else {
                    top = Math.min(top, points[j]);
                    bottom = Math.max(bottom, points[j]);
                }
            }
        }

        boolean overlaps(Candidate other) {
            double w = Math.min(right, other.right) - Math.max(left, other.left);
            double h = Math.min(bottom, other.bottom) - Math.max(top, other.top);
            if (w <= 0 || h <= 0) return false;
            double sum =
                    (right - left) * (bottom - top)
                            + (other.right - other.left) * (other.bottom - other.top);
            return 3 * w * h > sum; // IoU > 0.5
        }

        // Evaluate every pair, including every convex hull edge, on this 14-point contour.
        OcrGeometry.Box box(int w, int h, OcrRaster image) {
            for (int j = 0; j < 28; j += 2) {
                points[j] = Math.min(w - 1, Math.max(0, points[j])) * image.width / w;
                points[j + 1] = Math.min(h - 1, Math.max(0, points[j + 1])) * image.height / h;
            }
            double best = Double.MAX_VALUE;
            double[] quad = new double[8];
            for (int i = 0; i < 28; i += 2)
                for (int j = i + 2; j < 28; j += 2) {
                    double dx = points[j] - points[i], dy = points[j + 1] - points[i + 1];
                    double len = Math.hypot(dx, dy);
                    if (len < 1e-6) continue;
                    double ux = dx / len, uy = dy / len;
                    if (Math.abs(uy) > Math.abs(ux)) {
                        ux = dy / len;
                        uy = -dx / len;
                    }
                    if (ux < 0) {
                        ux = -ux;
                        uy = -uy;
                    }
                    double x0 = Double.MAX_VALUE, y0 = x0, x1 = -x0, y1 = -x0;
                    for (int k = 0; k < 28; k += 2) {
                        double x = points[k] * ux + points[k + 1] * uy,
                                y = points[k + 1] * ux - points[k] * uy;
                        x0 = Math.min(x0, x);
                        x1 = Math.max(x1, x);
                        y0 = Math.min(y0, y);
                        y1 = Math.max(y1, y);
                    }
                    double area = (x1 - x0) * (y1 - y0);
                    if (area >= best) continue;
                    best = area;
                    for (int k = 0; k < 4; k++) {
                        double x = k == 0 || k == 3 ? x0 : x1, y = k < 2 ? y0 : y1;
                        quad[2 * k] = Math.min(image.width - 1, Math.max(0, x * ux - y * uy));
                        quad[2 * k + 1] = Math.min(image.height - 1, Math.max(0, x * uy + y * ux));
                    }
                }
            double bw = Math.hypot(quad[2] - quad[0], quad[3] - quad[1]);
            double bh = Math.hypot(quad[6] - quad[0], quad[7] - quad[1]);
            return Math.min(bw, bh) >= 2 ? new OcrGeometry.Box(quad, bw, bh, score) : null;
        }
    }

    static List<OcrGeometry.Box> detect(
            OcrRaster image,
            int w,
            int h,
            FloatBuffer dense,
            FloatBuffer sparse,
            FloatBuffer coefficients,
            float[] basis)
            throws InterruptedException {
        Comparator<Candidate> rank =
                Comparator.comparingDouble((Candidate c) -> -c.score)
                        .thenComparingInt(c -> c.index);
        PriorityQueue<Candidate> top = new PriorityQueue<>(rank.reversed());
        for (int y = 0; y * 4 < h; y++)
            for (int x = 0; x * 4 < w; x++) {
                int i = y * GRID + x;
                double score = 1 / ((1 + Math.exp(-dense.get(i))) * (1 + Math.exp(-sparse.get(i))));
                if (score > .2 && (top.size() < 2000 || score > top.peek().score)) {
                    top.add(new Candidate(i, (float) score));
                    if (top.size() > 2000) top.remove();
                }
            }
        List<Candidate> sorted = new ArrayList<>(top), kept = new ArrayList<>();
        sorted.sort(rank);
        List<OcrGeometry.Box> result = new ArrayList<>();
        next:
        for (Candidate c : sorted) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            c.project(coefficients, basis);
            if (!(c.right - c.left >= 4 && c.bottom - c.top >= 4)) continue;
            for (Candidate prev : kept) if (prev.overlaps(c)) continue next;
            kept.add(c);
            OcrGeometry.Box box = c.box(w, h, image);
            if (box != null) result.add(box);
            if (result.size() > 1000)
                throw new IllegalArgumentException("Больше 1000 строк. Разделите документ на фото");
        }
        OcrGeometry.order(result);
        return result;
    }

    static int crop(OcrRaster image, OcrGeometry.Box box, FloatBuffer out) {
        boolean vertical = box.height >= 1.5 * box.width;
        double ratio = vertical ? box.height / box.width : box.width / box.height;
        int width = WIDTHS[Math.min(20, Math.max(1, (int) Math.rint(ratio))) - 1];
        double[] p = box.points;
        for (int y = 0; y < 32; y++)
            for (int x = 0; x < width; x++) {
                double u = vertical ? 1 - (y + .5) / 32 : (x + .5) / width;
                double v = vertical ? (x + .5) / width : (y + .5) / 32;
                double sx = ((1 - u) * p[0] + u * p[2]) * (1 - v) + ((1 - u) * p[6] + u * p[4]) * v;
                double sy = ((1 - u) * p[1] + u * p[3]) * (1 - v) + ((1 - u) * p[7] + u * p[5]) * v;
                sample(image, sx, sy, out, y * width + x, 32 * width, false);
            }
        return width;
    }

    static OcrGeometry.Text decode(FloatBuffer logits, String[] alphabet)
            throws InterruptedException {
        if (alphabet.length != CLASSES || logits.limit() % CLASSES != 0)
            throw new IllegalArgumentException("OCR: словарь не совпадает с моделью");
        int prev = -1, count = 0;
        StringBuilder text = new StringBuilder();
        double score = 0;
        for (int offset = 0; offset < logits.limit(); offset += CLASSES) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            int best = 0;
            float max = logits.get(offset);
            for (int i = 1; i < CLASSES; i++) {
                float v = logits.get(offset + i);
                if (v > max) {
                    max = v;
                    best = i;
                }
            }
            if (best != 0 && best != prev) {
                text.append(alphabet[best]);
                double sum = 0;
                for (int i = 0; i < CLASSES; i++) sum += Math.exp(logits.get(offset + i) - max);
                score += 1 / sum;
                count++;
            }
            prev = best;
        }
        return new OcrGeometry.Text(
                text.toString().trim(), count == 0 ? 0 : (float) (score / count));
    }
}
