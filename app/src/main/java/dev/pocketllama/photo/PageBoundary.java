package dev.pocketllama.photo;

import android.content.Context;
import android.graphics.*;
import android.os.*;
import android.view.TextureView;
import android.view.View;

import java.util.concurrent.*;

/** Bounded, droppable preview hints. A page is always saved independently. */
final class PageBoundary extends View implements AutoCloseable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final ExecutorService edges = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private double[] boundary;
    private long boundaryAt, lastDetection, revision;
    private int stable;
    private Bitmap scratch;
    private boolean busy, closed;

    PageBoundary(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        paint.setStrokeWidth(3 * getResources().getDisplayMetrics().density);
    }

    void reset() {
        revision++;
        boundary = null;
        stable = 0;
        if (scratch != null) {
            scratch.recycle();
            scratch = null;
        }
        invalidate();
    }

    void sample(TextureView texture) {
        long now = SystemClock.elapsedRealtime();
        int w = texture.getWidth(), h = texture.getHeight();
        if (closed || busy || w <= 0 || h <= 0 || now - lastDetection < 500) return;
        lastDetection = now;
        double scale = Math.min(1, Math.min(480.0 / w, 640.0 / h));
        int width = Math.max(1, (int) Math.round(w * scale));
        int height = Math.max(1, (int) Math.round(h * scale));
        if (scratch != null && (scratch.getWidth() != width || scratch.getHeight() != height))
            reset();
        Bitmap frame = scratch;
        scratch = null;
        try {
            if (frame == null) frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            if (texture.getBitmap(frame) == null) {
                frame.recycle();
                return;
            }
        } catch (RuntimeException | OutOfMemoryError e) {
            if (frame != null) frame.recycle();
            return;
        }
        submit(frame, revision);
    }

    private void submit(Bitmap frame, long ticket) {
        busy = true;
        edges.execute(
                () -> {
                    double[] found = null;
                    try {
                        found = DocumentEdges.detect(frame);
                    } catch (Exception | LinkageError | OutOfMemoryError ignored) {
                        /* The shutter remains usable. */
                    }
                    double[] result = found;
                    main.post(() -> display(frame, result, ticket));
                });
    }

    private void display(Bitmap frame, double[] q, long ticket) {
        busy = false;
        if (closed || ticket != revision) {
            frame.recycle();
            return;
        }
        scratch = frame;
        stable =
                q != null && boundary != null && ScanGeometry.distance(boundary, q) < .035
                        ? stable + 1
                        : 0;
        boundary = q;
        boundaryAt = SystemClock.elapsedRealtime();
        invalidate();
        if (q != null) postInvalidateDelayed(1601);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        double[] q = boundary;
        if (q == null || SystemClock.elapsedRealtime() - boundaryAt > 1600) return;
        path.rewind();
        path.moveTo((float) (q[0] * getWidth()), (float) (q[1] * getHeight()));
        for (int i = 1; i < 4; i++)
            path.lineTo((float) (q[i * 2] * getWidth()), (float) (q[i * 2 + 1] * getHeight()));
        path.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(stable >= 2 ? 0x183cdeaa : 0x18ffd180);
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(stable >= 2 ? 0xff78e3bd : 0xffffd180);
        canvas.drawPath(path, paint);
    }

    @Override
    public void close() {
        closed = true;
        reset();
        edges.shutdown();
    }
}
