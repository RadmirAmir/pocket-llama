package dev.pocketllama.photo;

import android.graphics.*;

import org.json.*;
import org.opencv.android.Utils;
import org.opencv.core.Mat;
import org.opencv.imgproc.Imgproc;

import java.io.*;

/** Non-destructive perspective/rotation/filter recipe. Only encrypted originals persist. */
public final class ScanImages {
    private ScanImages() {}

    public static Bitmap render(byte[] bytes, JSONObject page, int side) throws Exception {
        JSONObject scan = page.optJSONObject("scan");
        int turns = Math.floorMod(page.optInt("rotation"), 4);
        String filter = scan == null ? "color" : scan.optString("filter", "color");
        double[] q =
                scan == null
                        ? ScanGeometry.full()
                        : ScanGeometry.read(scan.optJSONArray("corners"));
        Bitmap source = PhotoImages.decode(bytes, Math.min(4096, Math.max(480, side)));
        if (turns == 0 && filter.equals("color") && java.util.Arrays.equals(q, ScanGeometry.full()))
            return source;
        Bitmap result;
        try {
            result = transform(source, q, turns, filter.equals("gray"));
        } finally {
            source.recycle();
        }
        if (!filter.equals("bw")) return result;
        // The source bitmap can be large. Release it before allocating OpenCV planes.
        try {
            threshold(result);
            return result;
        } catch (Exception | Error failure) {
            result.recycle();
            throw failure;
        }
    }

    private static Bitmap transform(Bitmap source, double[] q, int turns, boolean gray)
            throws IOException {
        int[] size = ScanGeometry.size(q, source.getWidth(), source.getHeight());
        int w = size[turns % 2], h = size[1 - turns % 2];
        float[] corners = {0, 0, w, 0, w, h, 0, h}, from = new float[8], to = new float[8];
        for (int i = 0; i < 4; i++) {
            from[2 * i] = (float) (q[2 * i] * source.getWidth());
            from[2 * i + 1] = (float) (q[2 * i + 1] * source.getHeight());
            // Rotate the corner correspondence. Crop, warp, quarter-turn and
            // grayscale now need just one destination bitmap and one draw.
            int target = 2 * ((i + turns) % 4);
            to[2 * i] = corners[target];
            to[2 * i + 1] = corners[target + 1];
        }
        Matrix map = new Matrix();
        if (!map.setPolyToPoly(from, 0, to, 0, 4))
            throw new IOException("Не удалось выпрямить страницу. Измените углы рамки");
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        if (gray) {
            ColorMatrix cm = new ColorMatrix();
            cm.setSaturation(0);
            paint.setColorFilter(new ColorMatrixColorFilter(cm));
        }
        Bitmap result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(result);
            canvas.drawColor(Color.WHITE);
            canvas.drawBitmap(source, map, paint);
            return result;
        } catch (RuntimeException | Error failure) {
            result.recycle();
            throw failure;
        }
    }

    private static void threshold(Bitmap image) {
        DocumentEdges.load();
        Mat gray = new Mat();
        try {
            Mat rgba = new Mat();
            try {
                Utils.bitmapToMat(image, rgba);
                Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY);
            } finally {
                rgba.release();
            }
            Imgproc.adaptiveThreshold(
                    gray,
                    gray,
                    255,
                    Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C,
                    Imgproc.THRESH_BINARY,
                    51,
                    15);
            Utils.matToBitmap(gray, image);
        } finally {
            gray.release();
        }
    }

    public static byte[] jpeg(Bitmap bitmap, int quality) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out))
            throw new IOException("Не удалось подготовить страницу");
        return out.toByteArray();
    }

    public static OcrRaster raster(Bitmap b) {
        int[] p = new int[b.getWidth() * b.getHeight()];
        b.getPixels(p, 0, b.getWidth(), 0, 0, b.getWidth(), b.getHeight());
        return new OcrRaster(b.getWidth(), b.getHeight(), p);
    }

    public static int[] dimensions(JSONObject p) throws Exception {
        JSONObject scan = p.optJSONObject("scan");
        int[] s =
                ScanGeometry.size(
                        scan == null
                                ? ScanGeometry.full()
                                : ScanGeometry.read(scan.optJSONArray("corners")),
                        p.getInt("width"),
                        p.getInt("height"));
        return p.optInt("rotation") % 2 == 0 ? s : new int[] {s[1], s[0]};
    }
}
