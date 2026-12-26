package dev.pocketllama.photo;

import android.Manifest;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.os.*;
import android.util.Size;
import android.view.*;
import android.widget.*;

import dev.pocketllama.I18n;
import dev.pocketllama.security.GateSession;
import dev.pocketllama.security.SecureActivity;

import org.json.JSONObject;

import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.*;

/** Camera2 multipage scanner. Every shutter commits an encrypted page immediately. */
public final class PhotoCameraActivity extends SecureActivity implements ScanCamera.Listener {
    private TextureView texture;
    private FrameLayout stage, preview;
    private PageBoundary overlay;
    private Button shutter, done, flash;
    private Switch auto;
    private TextView hint;
    private ScanCamera camera;
    private Size previewSize;
    private int sensorOrientation, displayRotation, pages;
    private boolean hasFlash, torch, newDocument, closing;
    private boolean active, streaming, capturing, saving, docReady, detectEnabled, retry;
    private volatile String documentId = "";
    private final ExecutorService save = Executors.newSingleThreadExecutor();

    @Override
    protected void onSecureCreate(Bundle state) {
        secureBack(this::finishScan);
        getWindow()
                .addFlags(
                        WindowManager.LayoutParams.FLAG_SECURE
                                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(Color.rgb(20, 23, 22));
        getWindow().setNavigationBarColor(Color.rgb(20, 23, 22));
        documentId = state == null ? getIntent().getStringExtra("id") : state.getString("id", "");
        if (documentId == null) documentId = "";
        newDocument = state == null ? documentId.isEmpty() : state.getBoolean("newDocument", false);
        content();
        setup();
    }

    private void content() {
        LinearLayout top = new LinearLayout(this);
        Button close = button(I18n.t("‹ Документ"));
        close.setOnClickListener(v -> finishScan());
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setMinimumHeight(dp(52));
        top.addView(close, new LinearLayout.LayoutParams(0, -2, 1));
        done = button(I18n.t("Готово"));
        done.setOnClickListener(v -> finishScan());
        top.addView(done, new LinearLayout.LayoutParams(-2, -2));
        stage = new FrameLayout(this);
        preview = new FrameLayout(this);
        texture = new TextureView(this);
        texture.setContentDescription(I18n.t("Предпросмотр камеры"));
        overlay = new PageBoundary(this);
        preview.addView(texture, new FrameLayout.LayoutParams(-1, -1));
        preview.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
        stage.addView(preview, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        stage.addOnLayoutChangeListener((v, a, b, c, d, e, f, g, h) -> fit());
        auto = new Switch(this);
        auto.setText(I18n.t("Границы документа"));
        auto.setTextColor(Color.WHITE);
        auto.setTextSize(14);
        detectEnabled =
                getSharedPreferences("scanner", MODE_PRIVATE).getBoolean("autoEdges", false);
        auto.setChecked(detectEnabled);
        auto.setOnCheckedChangeListener(
                (b, on) -> {
                    detectEnabled = on;
                    getSharedPreferences("scanner", MODE_PRIVATE)
                            .edit()
                            .putBoolean("autoEdges", on)
                            .apply();
                    overlay.reset();
                    hint.setText(
                            on
                                    ? I18n.t(
                                            "Наведите камеру на страницу. Рамку можно поправить"
                                                    + " после съёмки.")
                                    : I18n.t(
                                            "Снимок целиком · обрезку можно настроить в"
                                                    + " документе"));
                });
        flash = button(I18n.t("Вспышка"));
        flash.setContentDescription(I18n.t("Включить фонарик камеры"));
        flash.setEnabled(false);
        flash.setOnClickListener(
                v -> {
                    torch = !torch;
                    camera.torch(torch);
                    flash.setText(torch ? I18n.t("Свет: вкл.") : I18n.t("Свет: выкл."));
                    flash.setContentDescription(
                            torch
                                    ? I18n.t("Выключить фонарик камеры")
                                    : I18n.t("Включить фонарик камеры"));
                });
        hint = new TextView(this);
        hint.setText(I18n.t("Снимайте страницы по очереди · до 50 в документе"));
        hint.setTextColor(Color.rgb(204, 211, 203));
        hint.setTextSize(13);
        hint.setMinLines(2);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(dp(8), dp(8), dp(8), dp(10));
        hint.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        shutter = button(I18n.t("Снять страницу"));
        shutter.setTextColor(Color.rgb(20, 23, 22));
        shutter.setTextSize(18);
        shutter.setBackgroundTintList(
                android.content.res.ColorStateList.valueOf(Color.rgb(242, 242, 226)));
        shutter.setEnabled(false);
        shutter.setOnClickListener(v -> capture());
        shutter.setMinHeight(dp(64));
        ScanViewport root = new ScanViewport(this, top, stage, auto, flash, hint, shutter);
        root.setBackgroundColor(Color.rgb(20, 23, 22));
        root.setPadding(dp(14), 0, dp(14), dp(12));
        setContentView(root);
        getWindow()
                .getDecorView()
                .setSystemUiVisibility(
                        getWindow().getDecorView().getSystemUiVisibility()
                                & ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                                        | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR));
        if (Build.VERSION.SDK_INT >= 30 && getWindow().getInsetsController() != null)
            getWindow()
                    .getInsetsController()
                    .setSystemBarsAppearance(
                            0,
                            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        root.setOnApplyWindowInsetsListener(
                (v, insets) -> {
                    if (Build.VERSION.SDK_INT >= 30) {
                        Insets b =
                                insets.getInsets(
                                        WindowInsets.Type.systemBars()
                                                | WindowInsets.Type.displayCutout());
                        root.setPadding(
                                dp(14) + b.left, b.top, dp(14) + b.right, dp(12) + b.bottom);
                    }
                    return insets;
                });
    }

    private void setup() {
        camera = new ScanCamera(this, this);
        texture.setSurfaceTextureListener(
                new TextureView.SurfaceTextureListener() {
                    public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) {
                        open();
                    }

                    public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) {
                        transform(w, h);
                        overlay.reset();
                    }

                    public boolean onSurfaceTextureDestroyed(SurfaceTexture t) {
                        detached();
                        return camera.discard(t);
                    }

                    public void onSurfaceTextureUpdated(SurfaceTexture t) {
                        if (!active || !streaming) return;
                        if (displayRotation != rotation()) fit();
                        if (detectEnabled && !capturing) overlay.sample(texture);
                    }
                });
        buttons();
        save.execute(this::prepareDocument);
        if (!allowed()) requestPermissions(new String[] {Manifest.permission.CAMERA}, 41);
    }

    private void prepareDocument() {
        try {
            int count = 0;
            if (!documentId.isEmpty()) {
                DocumentStore ds = new DocumentStore(this);
                documentId = ds.resolve(documentId);
                JSONObject d = ds.get(documentId);
                if ("processing".equals(d.optString("state")))
                    throw new IOException(I18n.t("Сначала остановите OCR документа"));
                count = d.getJSONArray("pages").length();
            }
            int initial = count;
            runOnUiThread(
                    () -> {
                        if (isDestroyed() || closing) return;
                        pages = initial;
                        docReady = true;
                        buttons();
                    });
        } catch (Exception e) {
            runOnUiThread(() -> problem(I18n.status(e.getMessage())));
        }
    }

    private boolean allowed() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private Button button(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setMinWidth(dp(48));
        b.setMaxLines(2);
        b.setTextColor(Color.WHITE);
        b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.TRANSPARENT));
        b.setMinHeight(dp(48));
        return b;
    }

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }

    private void buttons() {
        boolean idle = !capturing && !closing;
        auto.setEnabled(idle);
        shutter.setText(retry ? I18n.t("Повторить") : I18n.t("Снять страницу"));
        shutter.setEnabled(
                idle
                        && docReady
                        && active
                        && (streaming || retry)
                        && pages < DocumentStore.MAX_PAGES);
        done.setEnabled(idle && docReady);
        done.setText(String.format(java.util.Locale.ROOT, I18n.t("Готово · %d"), pages));
        flash.setEnabled(idle && streaming && hasFlash);
    }

    private int rotation() {
        Display display = texture.getDisplay();
        return display == null ? displayRotation : display.getRotation() * 90;
    }

    private void fit() {
        if (previewSize == null || stage.getWidth() < 1 || stage.getHeight() < 1) return;
        displayRotation = rotation();
        int relative = (sensorOrientation - displayRotation + 360) % 360;
        Size bounds = ScanViewport.fit(previewSize, relative, stage.getWidth(), stage.getHeight());
        int w = bounds.getWidth(), h = bounds.getHeight();
        if (preview.getWidth() != w || preview.getHeight() != h)
            preview.setLayoutParams(new FrameLayout.LayoutParams(w, h, Gravity.CENTER));
        transform(w, h);
        overlay.reset();
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration updated) {
        super.onConfigurationChanged(updated);
        if (camera == null) return;
        stage.requestApplyInsets();
        camera.refreshOrientation();
        fit();
    }

    private void transform(int w, int h) {
        if (w < 1 || h < 1) return;
        Matrix matrix = new Matrix();
        // TextureView already applies the sensor orientation. Only undo the
        // display rotation, keeping the whole page in a fitted rectangle.
        if (displayRotation % 180 != 0)
            matrix.setScale((float) h / w, (float) w / h, w / 2f, h / 2f);
        matrix.postRotate(-displayRotation, w / 2f, h / 2f);
        texture.setTransform(matrix);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!secureInitialized() || !GateSession.isOpen()) return;
        active = true;
        open();
    }

    private void open() {
        if (!active || closing || !texture.isAvailable() || !allowed() || !GateSession.isOpen())
            return;
        SurfaceTexture target = texture.getSurfaceTexture();
        if (target == null) return;
        retry = false;
        camera.start(target);
        buttons();
    }

    @Override
    public void ready(Size size, int sensor, boolean flashAvailable) {
        previewSize = size;
        sensorOrientation = sensor;
        hasFlash = flashAvailable;
        streaming = true;
        if (hasFlash && torch) camera.torch(true);
        fit();
        buttons();
    }

    @Override
    public void failed(String reason) {
        detached();
        retry = true;
        problem(reason);
    }

    private void capture() {
        if (!active
                || capturing
                || closing
                || !docReady
                || pages >= DocumentStore.MAX_PAGES
                || !GateSession.isOpen()) return;
        if (retry) {
            open();
            return;
        }
        if (!streaming) return;
        capturing = true;
        overlay.reset();
        buttons();
        hint.setText(I18n.t("Сохраняем страницу…"));
        camera.capture(rotation());
    }

    @Override
    public void captured(byte[] data) {
        if (!active || !capturing || saving || !GateSession.isOpen()) {
            Arrays.fill(data, (byte) 0);
            return;
        }
        saving = true;
        boolean crop = detectEnabled;
        save.execute(() -> savePage(data, crop));
    }

    private void savePage(byte[] data, boolean crop) {
        String page = null;
        String error = null;
        try {
            page = PhotoImages.save(this, data);
            if (crop) applyEdges(page, data);
            DocumentStore ds = new DocumentStore(this, OcrModels.selected(this));
            if (documentId.isEmpty()) documentId = ds.create();
            ds.add(documentId, page);
        } catch (Exception | OutOfMemoryError | LinkageError e) {
            error =
                    page == null
                            ? I18n.t("Не удалось получить фото")
                            : I18n.t(
                                    "Не удалось добавить страницу. Сохранённый снимок доступен в"
                                            + " списке документов. Проверьте свободное место.");
        } finally {
            Arrays.fill(data, (byte) 0);
        }
        String failure = error;
        runOnUiThread(() -> saved(failure));
    }

    private void applyEdges(String page, byte[] original) {
        // The same orientation-aware decoder is used for the normalized page.
        // Skip a full encrypted JPEG read for the optional 720 px crop hint.
        try {
            Bitmap small = PhotoImages.decode(original, 720);
            try {
                double[] q = DocumentEdges.detect(small);
                if (q != null) new PhotoStore(this).scan(page, ScanGeometry.json(q), "color");
            } finally {
                small.recycle();
            }
        } catch (Exception | OutOfMemoryError | LinkageError ignored) {
            // The encrypted original can still be attached and cropped manually.
        }
    }

    private void saved(String error) {
        if (isDestroyed()) return;
        capturing = false;
        saving = false;
        if (error != null) {
            problem(error);
            return;
        }
        pages++;
        hint.setText(
                String.format(
                        java.util.Locale.ROOT,
                        I18n.t("Страница %d сохранена. Снимите следующую или нажмите «Готово»."),
                        pages));
        buttons();
    }

    private void finishScan() {
        if (capturing || closing || !GateSession.isOpen()) return;
        closing = true;
        camera.stop();
        buttons();
        save.execute(
                () -> {
                    boolean keep = !documentId.isEmpty();
                    try {
                        if (newDocument && keep) {
                            DocumentStore ds = new DocumentStore(this);
                            if (ds.get(documentId).getJSONArray("pages").length() == 0) {
                                ds.delete(documentId);
                                keep = false;
                            }
                        }
                    } catch (Exception ignored) {
                        /* Never delete a document we cannot inspect. */
                    }
                    boolean open = keep;
                    runOnUiThread(
                            () -> {
                                if (isDestroyed()) return;
                                if (open)
                                    setResult(RESULT_OK, new Intent().putExtra("id", documentId));
                                finish();
                            });
                });
    }

    private void problem(String text) {
        if (isFinishing() || isDestroyed()) return;
        hint.setText(text == null ? I18n.t("Не удалось открыть сканер") : text);
        buttons();
    }

    @Override
    public void onRequestPermissionsResult(int r, String[] p, int[] results) {
        super.onRequestPermissionsResult(r, p, results);
        if (r == 41 && !deferResult(this::permissionResult)) permissionResult();
    }

    private void permissionResult() {
        if (allowed()) open();
        else problem(I18n.t("Разрешите камеру в настройках Android или импортируйте страницы"));
    }

    @Override
    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putString("id", documentId);
        b.putBoolean("newDocument", newDocument);
    }

    private void detached() {
        streaming = false;
        retry = false;
        overlay.reset();
        if (capturing && !saving) {
            capturing = false;
            hint.setText(I18n.t("Съёмка прервалась. Сохранённые страницы находятся в документе."));
        }
        buttons();
    }

    @Override
    protected void onVaultLocked() {
        if (camera == null) return;
        active = false;
        camera.stop();
        detached();
    }

    @Override
    protected void onPause() {
        onVaultLocked();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (camera != null) camera.close();
        if (overlay != null) overlay.close();
        save.shutdown();
        super.onDestroy();
    }
}
