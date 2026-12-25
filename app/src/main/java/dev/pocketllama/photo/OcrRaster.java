package dev.pocketllama.photo;

import java.nio.FloatBuffer;

/** Small, platform-independent raster. No full-size float image or image-wide JS/base64 copies. */
public final class OcrRaster {
    public final int width, height;
    public final int[] pixels;

    public OcrRaster(int width, int height, int[] pixels) {
        if (width < 1
                || height < 1
                || (long) width * height != pixels.length
                || pixels.length > 12000000) throw new IllegalArgumentException("Размер фото");
        this.width = width;
        this.height = height;
        this.pixels = pixels;
    }

    public OcrRaster rotate(int quarterTurns) {
        int turns = ((quarterTurns % 4) + 4) % 4;
        if (turns == 0) return this;
        int w = turns % 2 == 0 ? width : height, h = turns % 2 == 0 ? height : width;
        int[] out = new int[pixels.length];
        for (int y = 0; y < height; y++)
            for (int x = 0; x < width; x++) {
                int dx = turns == 1 ? height - 1 - y : turns == 2 ? width - 1 - x : y;
                int dy = turns == 1 ? x : turns == 2 ? height - 1 - y : width - 1 - x;
                out[dy * w + dx] = pixels[y * width + x];
            }
        return new OcrRaster(w, h, out);
    }

    private static float interpolate(int a, int b, int c, int d, double fx, double fy, int shift) {
        return (float)
                ((((a >> shift) & 255) * (1 - fx) + ((b >> shift) & 255) * fx) * (1 - fy)
                        + (((c >> shift) & 255) * (1 - fx) + ((d >> shift) & 255) * fx) * fy);
    }

    // Resolve the four source pixels once per sample. Both graphs expect BGR planes.
    private void sample(FloatBuffer dst, int at, int plane, double x, double y) {
        x = Math.max(0, Math.min(width - 1, x));
        y = Math.max(0, Math.min(height - 1, y));
        int left = (int) x, top = (int) y;
        int right = Math.min(width - 1, left + 1), bottom = Math.min(height - 1, top + 1);
        int a = pixels[top * width + left], b = pixels[top * width + right];
        int c = pixels[bottom * width + left], d = pixels[bottom * width + right];
        double fx = x - left, fy = y - top;
        float blue = interpolate(a, b, c, d, fx, fy, 0);
        float green = interpolate(a, b, c, d, fx, fy, 8);
        float red = interpolate(a, b, c, d, fx, fy, 16);
        dst.put(at, blue / 127.5f - 1);
        dst.put(at + plane, green / 127.5f - 1);
        dst.put(at + plane * 2, red / 127.5f - 1);
    }

    // Most document backgrounds are a single colour. Preserve the exact BGR
    // normalisation, including the order and precision of the old divisions.
    private static final float[] BLUE = detectorValues(.485, .229);
    private static final float[] GREEN = detectorValues(.456, .224);
    private static final float[] RED = detectorValues(.406, .225);

    private static float[] detectorValues(double mean, double scale) {
        float[] table = new float[256];
        for (int i = 0; i < 256; i++) table[i] = (float) ((i / 255. - mean) / scale);
        return table;
    }

    private static void putColor(FloatBuffer dst, int at, int plane, int rgb) {
        dst.put(at, BLUE[rgb & 255]);
        dst.put(at + plane, GREEN[(rgb >>> 8) & 255]);
        dst.put(at + 2 * plane, RED[(rgb >>> 16) & 255]);
    }

    void detector(FloatBuffer dst, int w, int h) throws InterruptedException {
        int plane = w * h;
        if (w == width && h == height) {
            for (int at = 0; at < plane; at++) {
                if ((at & 16383) == 0 && Thread.currentThread().isInterrupted())
                    throw new InterruptedException();
                putColor(dst, at, plane, pixels[at]);
            }
            return;
        }
        // Fractional source coordinates repeat in every row of a resized page.
        int[] left = new int[w], right = new int[w];
        double[] fx = new double[w];
        for (int x = 0; x < w; x++) {
            double sx = Math.max(0, Math.min(width - 1, (x + .5) * width / w - .5));
            left[x] = (int) sx;
            right[x] = Math.min(width - 1, left[x] + 1);
            fx[x] = sx - left[x];
        }
        for (int y = 0; y < h; y++) {
            if ((y & 31) == 0 && Thread.currentThread().isInterrupted())
                throw new InterruptedException();
            double sy = Math.max(0, Math.min(height - 1, (y + .5) * height / h - .5));
            int top = (int) sy * width, bottom = Math.min(height - 1, (int) sy + 1) * width;
            double fy = sy - (int) sy;
            for (int x = 0; x < w; x++) {
                int at = y * w + x;
                int a = pixels[top + left[x]], b = pixels[top + right[x]];
                int c = pixels[bottom + left[x]], d = pixels[bottom + right[x]];
                if (a == b && a == c && a == d) {
                    putColor(dst, at, plane, a);
                } else {
                    float blue = interpolate(a, b, c, d, fx[x], fy, 0);
                    float green = interpolate(a, b, c, d, fx[x], fy, 8);
                    float red = interpolate(a, b, c, d, fx[x], fy, 16);
                    dst.put(at, (float) ((blue / 255. - .485) / .229));
                    dst.put(at + plane, (float) ((green / 255. - .456) / .224));
                    dst.put(at + plane * 2, (float) ((red / 255. - .406) / .225));
                }
            }
        }
    }

    void recognizer(
            FloatBuffer dst, int index, OcrGeometry.Box box, int contentWidth, int paddedWidth) {
        int plane = 48 * paddedWidth;
        int base = index * 3 * plane;
        double[] p = box.points;
        for (int y = 0; y < 48; y++) {
            double v = (y + .5) / 48;
            int row = base + y * paddedWidth;
            for (int x = 0; x < contentWidth; x++) {
                double u = (x + .5) / contentWidth;
                double sx = (p[0] * (1 - u) + p[2] * u) * (1 - v) + (p[6] * (1 - u) + p[4] * u) * v;
                double sy = (p[1] * (1 - u) + p[3] * u) * (1 - v) + (p[7] * (1 - u) + p[5] * u) * v;
                sample(dst, row + x, plane, sx, sy);
            }
            // Last page or previous line may have been wider in this reused buffer.
            for (int x = contentWidth; x < paddedWidth; x++) {
                dst.put(row + x, 0);
                dst.put(row + x + plane, 0);
                dst.put(row + x + 2 * plane, 0);
            }
        }
    }
}
