package dev.pocketllama.photo;

import android.content.Context;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.*;
import android.util.Size;
import android.view.Surface;

import dev.pocketllama.I18n;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.*;

/**
 * A single looper owns Camera2, ImageReader and every use of a borrowed Image. The screen owns the
 * TextureView. Its callbacks run only on the main thread.
 */
final class ScanCamera implements AutoCloseable {
    interface Listener {
        void ready(Size size, int sensor, boolean flash);

        void failed(String reason);

        void captured(byte[] jpeg);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread thread = new HandlerThread("scanner-camera");
    private final Handler worker;
    private final CameraManager manager;
    private final Listener listener;
    // Only this request crosses threads. Its identity fences every late callback.
    private volatile Stream requested;
    private Stream current;
    private boolean shutdown;

    ScanCamera(Context context, Listener listener) {
        manager = context.getApplicationContext().getSystemService(CameraManager.class);
        this.listener = listener;
        thread.start();
        worker = new Handler(thread.getLooper());
    }

    void start(SurfaceTexture texture) {
        if (requested != null) return;
        requested = new Stream(texture);
        worker.post(this::reconcile);
    }

    void stop() {
        requested = null;
        worker.post(this::reconcile);
    }

    boolean discard(SurfaceTexture texture) {
        stop();
        // A false listener result transfers release to us, after the producer closes.
        return !worker.post(texture::release);
    }

    void torch(boolean on) {
        Stream stream = requested;
        if (stream != null)
            worker.post(
                    () -> {
                        if (!stream.live()) return;
                        stream.light = on && stream.flash;
                        stream.repeat();
                    });
    }

    void refreshOrientation() {
        Stream stream = requested;
        if (stream != null) worker.post(stream::refreshOrientation);
    }

    void capture(int rotation) {
        Stream stream = requested;
        if (stream != null) worker.post(() -> stream.capture(rotation));
    }

    @Override
    public void close() {
        requested = null;
        worker.post(
                () -> {
                    shutdown = true;
                    reconcile();
                });
    }

    // Wait for onClosed before reopening. This also handles Home while
    // openCamera is still waiting for onOpened or onError.
    private void reconcile() {
        Stream next = requested;
        if (current != null) {
            if (current != next) current.release();
        } else if (shutdown) thread.quitSafely();
        else if (next != null && !next.closing) {
            current = next;
            current.open();
        }
    }

    private final class Stream extends CameraDevice.StateCallback {
        private final SurfaceTexture texture;
        private CameraDevice device;
        private CameraCaptureSession session;
        private Surface surface;
        private ImageReader reader;
        private int sensor;
        private Size preview;
        private boolean flash, light, continuousFocus, closing, opening;
        private Shot shot;

        Stream(SurfaceTexture texture) {
            this.texture = texture;
        }

        boolean live() {
            return !closing && requested == this;
        }

        void open() {
            try {
                for (String id : manager.getCameraIdList()) {
                    CameraCharacteristics c = manager.getCameraCharacteristics(id);
                    if (!Objects.equals(
                            c.get(CameraCharacteristics.LENS_FACING),
                            CameraCharacteristics.LENS_FACING_BACK)) continue;
                    prepare(c);
                    if (!live()) {
                        release();
                        return;
                    }
                    manager.openCamera(id, this, worker);
                    opening = true;
                    return;
                }
                fail(I18n.t("Задняя камера недоступна"));
            } catch (SecurityException revoked) {
                // Permission can change after the screen checked it and before this worker runs.
                fail(I18n.t("Разрешите камеру в настройках Android или импортируйте страницы"));
            } catch (Exception | OutOfMemoryError e) {
                fail(
                        e instanceof IOException
                                ? I18n.status(e.getMessage())
                                : I18n.t("Не удалось открыть камеру"));
            }
        }

        private void prepare(CameraCharacteristics c) throws IOException {
            sensor = Objects.requireNonNull(c.get(CameraCharacteristics.SENSOR_ORIENTATION));
            flash = Boolean.TRUE.equals(c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE));
            int[] modes = c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
            if (modes != null)
                for (int mode : modes)
                    if (mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                        continuousFocus = true;
            StreamConfigurationMap map =
                    c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) throw new IOException(I18n.t("Камера недоступна"));
            Size photo = choose(map.getOutputSizes(ImageFormat.JPEG), true, 4. / 3);
            preview =
                    choose(
                            map.getOutputSizes(SurfaceTexture.class),
                            false,
                            (double) photo.getWidth() / photo.getHeight());
            texture.setDefaultBufferSize(preview.getWidth(), preview.getHeight());
            surface = new Surface(texture);
            reader =
                    ImageReader.newInstance(
                            photo.getWidth(), photo.getHeight(), ImageFormat.JPEG, 2);
            reader.setOnImageAvailableListener(this::receive, worker);
        }

        @Override
        public void onOpened(CameraDevice camera) {
            opening = false;
            device = camera;
            if (closing) {
                camera.close();
                return;
            }
            if (!live()) {
                release();
                return;
            }
            try {
                device.createCaptureSession(
                        Arrays.asList(surface, reader.getSurface()),
                        new CameraCaptureSession.StateCallback() {
                            @Override
                            public void onConfigured(CameraCaptureSession s) {
                                if (!live()) {
                                    s.close();
                                    return;
                                }
                                session = s;
                                if (repeat()) reportReady();
                            }

                            @Override
                            public void onConfigureFailed(CameraCaptureSession s) {
                                if (live()) fail(I18n.t("Не удалось настроить камеру"));
                            }
                        },
                        worker);
            } catch (Exception e) {
                fail(I18n.t("Камера недоступна"));
            }
        }

        @Override
        public void onDisconnected(CameraDevice d) {
            disconnected(d, I18n.t("Камера отключена"));
        }

        @Override
        public void onError(CameraDevice d, int error) {
            disconnected(d, I18n.t("Камера занята другим приложением"));
        }

        private void disconnected(CameraDevice d, String reason) {
            opening = false;
            device = d;
            if (closing) d.close();
            else fail(reason);
        }

        @Override
        public void onClosed(CameraDevice d) {
            if (current != this) return;
            device = null;
            if (!closing) fail(I18n.t("Камера отключена"));
            else finished();
        }

        private CaptureRequest.Builder request(int template, Surface target)
                throws CameraAccessException {
            CaptureRequest.Builder r = device.createCaptureRequest(template);
            r.addTarget(target);
            if (continuousFocus)
                r.set(
                        CaptureRequest.CONTROL_AF_MODE,
                        CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            if (flash)
                r.set(
                        CaptureRequest.FLASH_MODE,
                        light ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
            return r;
        }

        private boolean repeat() {
            if (!live() || session == null) return false;
            try {
                session.setRepeatingRequest(
                        request(CameraDevice.TEMPLATE_PREVIEW, surface).build(), null, worker);
                return true;
            } catch (Exception e) {
                fail(I18n.t("Не удалось включить предпросмотр"));
                return false;
            }
        }

        private void reportReady() {
            int angle = sensor;
            main.post(
                    () -> {
                        if (requested == this) listener.ready(preview, angle, flash);
                    });
        }

        // SENSOR_ORIENTATION can change on a foldable even while its camera remains open.
        // Query the service on the camera worker, never from a per-frame callback.
        private void refreshOrientation() {
            if (Build.VERSION.SDK_INT < 32 || !live() || device == null) return;
            try {
                Integer current =
                        manager.getCameraCharacteristics(device.getId())
                                .get(CameraCharacteristics.SENSOR_ORIENTATION);
                if (current != null && current != sensor) {
                    sensor = current;
                    if (session != null) reportReady();
                }
            } catch (CameraAccessException | IllegalArgumentException | SecurityException e) {
                fail(I18n.t("Камера недоступна"));
            }
        }

        private void capture(int rotation) {
            if (!live() || shot != null) return;
            refreshOrientation();
            if (!live()) return;
            try {
                CaptureRequest.Builder r =
                        request(CameraDevice.TEMPLATE_STILL_CAPTURE, reader.getSurface());
                r.set(CaptureRequest.JPEG_QUALITY, (byte) 95);
                r.set(CaptureRequest.JPEG_ORIENTATION, (sensor - rotation + 360) % 360);
                shot = new Shot();
                session.capture(r.build(), shot, worker);
                worker.postDelayed(shot, 12000);
            } catch (Exception e) {
                fail(I18n.t("Не удалось снять страницу"));
            }
        }

        private final class Shot extends CameraCaptureSession.CaptureCallback implements Runnable {
            @Override
            public void run() {
                if (shot == this && live()) fail(I18n.t("Камера не ответила. Попробуйте ещё раз"));
            }

            @Override
            public void onCaptureFailed(
                    CameraCaptureSession s, CaptureRequest request, CaptureFailure failure) {
                if (shot == this && live()) fail(I18n.t("Не удалось снять страницу"));
            }
        }

        private void endShot() {
            if (shot != null) worker.removeCallbacks(shot);
            shot = null;
        }

        private void receive(ImageReader source) {
            if (!live() || reader != source) return;
            byte[] copy = null;
            try (Image image = source.acquireLatestImage()) {
                if (image == null || shot == null) return;
                ByteBuffer buffer = image.getPlanes()[0].getBuffer();
                if (buffer.remaining() > 24 * 1024 * 1024)
                    throw new IOException(I18n.t("Слишком большое фото"));
                copy = new byte[buffer.remaining()];
                buffer.get(copy);
            } catch (Exception | OutOfMemoryError e) {
                if (copy != null) Arrays.fill(copy, (byte) 0);
                fail(
                        e instanceof IOException
                                ? e.getMessage()
                                : I18n.t("Не удалось получить фото"));
                return;
            }
            endShot();
            byte[] data = copy;
            main.post(
                    () -> {
                        if (requested == this) listener.captured(data);
                        else Arrays.fill(data, (byte) 0);
                    });
        }

        private void fail(String reason) {
            if (closing) return;
            main.post(
                    () -> {
                        if (requested != this) return;
                        requested = null;
                        listener.failed(reason);
                    });
            // Retire the reader on failure. A late JPEG cannot be mistaken
            // for the first shot of the next session.
            release();
        }

        private void release() {
            if (closing) return;
            closing = true;
            endShot();
            if (session != null) session.close();
            if (device != null) device.close();
            if (reader != null) reader.close();
            if (surface != null) surface.release();
            if (device == null && !opening) finished();
        }

        private void finished() {
            current = null;
            if (requested != this) reconcile();
        }
    }

    static Size choose(Size[] sizes, boolean photo, double ratio) throws IOException {
        Size best = null;
        double score = Double.MAX_VALUE;
        if (sizes != null)
            for (Size size : sizes) {
                long area = (long) size.getWidth() * size.getHeight();
                if (area < 1
                        // Include common 4032 × 3024 sensors. Decode still caps the working bitmap.
                        || area > (photo ? 4096L * 3072 : 1920L * 1080)
                        || Math.max(size.getWidth(), size.getHeight()) > (photo ? 4096 : 1920))
                    continue;
                double cost =
                        Math.abs((double) size.getWidth() / size.getHeight() - ratio) * 1e8 - area;
                if (cost < score) {
                    score = cost;
                    best = size;
                }
            }
        if (best == null) throw new IOException(I18n.t("Нет подходящего режима камеры"));
        return best;
    }
}
