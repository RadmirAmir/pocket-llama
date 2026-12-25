package dev.pocketllama.photo;

import android.graphics.Bitmap;

import org.opencv.android.Utils;
import org.opencv.core.*;
import org.opencv.imgproc.Imgproc;

import java.util.*;

/** Geometry only. This preview helper is independent of Surya's learned text detector. */
public final class DocumentEdges {
    private static boolean loaded;

    public static synchronized void load() {
        if (!loaded) {
            System.loadLibrary("opencv_java4");
            loaded = true;
        }
    }

    private static final int LIMIT = 30;

    private DocumentEdges() {}

    public static double[] detect(Bitmap image) throws Exception {
        load();
        Mat gray = new Mat(), edges = new Mat(), hierarchy = new Mat();
        List<MatOfPoint> contours = new ArrayList<>();
        try {
            Mat rgba = new Mat();
            try {
                Utils.bitmapToMat(image, rgba);
                Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY);
            } finally {
                rgba.release();
            }
            Imgproc.GaussianBlur(gray, gray, new Size(5, 5), 0);
            Imgproc.Canny(gray, edges, 40, 120);
            Mat kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, new Size(5, 5));
            try {
                Imgproc.morphologyEx(edges, edges, Imgproc.MORPH_CLOSE, kernel);
            } finally {
                kernel.release();
            }
            Imgproc.findContours(
                    edges, contours, hierarchy, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE);
            return largest(contours, image.getWidth(), image.getHeight());
        } finally {
            for (Mat c : contours) c.release();
            gray.release();
            edges.release();
            hierarchy.release();
        }
    }

    private static double[] largest(List<MatOfPoint> contours, int width, int height)
            throws InterruptedException {
        // A camera frame may contain thousands of small contours. Cross JNI only
        // once per area and keep the same stable top-30 order, including frame edges.
        double total = (double) width * height;
        double[] areas = new double[LIMIT];
        MatOfPoint[] best = new MatOfPoint[LIMIT];
        for (MatOfPoint c : contours) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            double area = Imgproc.contourArea(c);
            if (area < total * .15 || area <= areas[LIMIT - 1]) continue;
            int i = LIMIT - 1;
            while (i > 0 && area > areas[i - 1]) {
                areas[i] = areas[i - 1];
                best[i] = best[i - 1];
                i--;
            }
            areas[i] = area;
            best[i] = c;
        }
        double score = 0;
        double[] quad = null;
        for (int i = 0; i < LIMIT && best[i] != null; i++) {
            if (areas[i] > total * .985) continue;
            double[] candidate = corners(best[i], width, height);
            if (candidate == null) continue;
            double area = ScanGeometry.area(candidate);
            if (area > score) {
                score = area;
                quad = candidate;
            }
        }
        return quad;
    }

    private static double[] corners(MatOfPoint contour, int width, int height) {
        MatOfPoint2f points = new MatOfPoint2f(), approx = new MatOfPoint2f();
        MatOfPoint integer = new MatOfPoint();
        try {
            contour.convertTo(points, CvType.CV_32F);
            Imgproc.approxPolyDP(points, approx, .025 * Imgproc.arcLength(points, true), true);
            if (approx.total() != 4) return null;
            Point[] p = approx.toArray();
            integer.fromArray(p);
            if (!Imgproc.isContourConvex(integer)) return null;
            double[] q = new double[8];
            for (int k = 0; k < 4; k++) {
                q[k * 2] = Math.max(0, Math.min(1, p[k].x / width));
                q[k * 2 + 1] = Math.max(0, Math.min(1, p[k].y / height));
            }
            return ScanGeometry.order(q);
        } catch (IllegalArgumentException invalid) {
            return null;
        } finally {
            points.release();
            approx.release();
            integer.release();
        }
    }
}
