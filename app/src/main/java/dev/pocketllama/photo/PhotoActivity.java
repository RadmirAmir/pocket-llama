package dev.pocketllama.photo;

import static dev.pocketllama.UiMessage.object;

import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.view.WindowManager;
import android.webkit.*;
import android.widget.FrameLayout;

import dev.pocketllama.*;
import dev.pocketllama.security.GateSession;
import dev.pocketllama.voice.*;

import org.json.*;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

/** Local document shell. Authenticated private image routes; no image-to-JavaScript bridge. */
public final class PhotoActivity extends dev.pocketllama.security.SecureActivity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final PagePreviews previews = new PagePreviews();
    private WebView web;
    private volatile PhotoStore store;
    private DocumentStore docs;
    private ScanJobs jobs;
    private volatile boolean destroyed, ready, resumed, importing, exporting;
    private volatile String selected = "",
            importDocument = "",
            exportDocument = "",
            exportFormat = "";
    private boolean pendingBoot;

    @Override
    protected void onSecureCreate(Bundle state) {
        secureBack(this::navigateBack);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        selected = state == null ? getIntent().getStringExtra("id") : state.getString("id", "");
        if (state != null) {
            importDocument = state.getString("importDocument", "");
            exportDocument = state.getString("exportDocument", "");
            exportFormat = state.getString("exportFormat", "");
        }
        FrameLayout root = new FrameLayout(this);
        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        UiHost.attach(this, root, web, url -> previews.serve(url, destroyed ? null : store));
        web.getSettings().setSupportZoom(true);
        web.getSettings().setBuiltInZoomControls(true);
        web.getSettings().setDisplayZoomControls(false);
        web.addJavascriptInterface(new Bridge(), "Photos");
        io.execute(this::initialize);
        web.loadUrl(UiHost.ORIGIN + "photos.html");
    }

    private void initialize() {
        try {
            store = new PhotoStore(this);
            docs = new DocumentStore(this);
            jobs = new ScanJobs(this, store, docs);
            store.recover();
        } catch (Exception e) {
            error(e);
        }
    }

    private void boot() {
        if (!resumed || !GateSession.isOpen()) {
            pendingBoot = true;
            return;
        }
        pendingBoot = false;
        long epoch = GateSession.epoch();
        io.execute(
                () -> {
                    try {
                        if (!GateSession.accepts(epoch)) {
                            main.post(() -> pendingBoot = true);
                            return;
                        }
                        if (store == null || docs == null)
                            throw new IOException(I18n.t("Хранилище ещё открывается"));
                        if (selected != null && !selected.isEmpty())
                            selected = docs.resolve(selected);
                        emit(
                                "boot",
                                object(
                                        "id",
                                        selected == null ? "" : selected,
                                        "token",
                                        previews.token,
                                        "page",
                                        getIntent().getStringExtra("page"),
                                        "model",
                                        new SuryaAssets(this).status()));
                    } catch (Exception e) {
                        error(e);
                    }
                });
    }

    public final class Bridge {
        @JavascriptInterface
        public String language() {
            return I18n.language();
        }

        @JavascriptInterface
        public String translations() {
            return I18n.dictionary();
        }

        @JavascriptInterface
        public String appearance() {
            return UiHost.appearance(PhotoActivity.this);
        }

        @JavascriptInterface
        public void ready() {
            if (destroyed) return;
            ready = true;
            main.post(
                    () -> {
                        if (!destroyed) boot();
                    });
        }

        @JavascriptInterface
        public void call(String request, String action, String payload) {
            if (destroyed
                    || request == null
                    || request.length() > 80
                    || action == null
                    || payload == null
                    || payload.length() > 1600000) return;
            long epoch = GateSession.epoch();
            if (!GateSession.accepts(epoch)) {
                reject(request, new IOException(I18n.t("Введите код входа")));
                return;
            }
            try {
                io.execute(
                        () -> {
                            if (destroyed) return;
                            try {
                                GateSession.requireOpen(epoch);
                                if (store == null || docs == null)
                                    throw new IOException(I18n.t("Хранилище ещё открывается"));
                                JSONObject result = act(action, new JSONObject(payload), epoch);
                                GateSession.requireOpen(epoch);
                                reply(request, result);
                            } catch (Exception e) {
                                reject(request, e);
                            } catch (OutOfMemoryError e) {
                                reject(
                                        request,
                                        new IOException(
                                                I18n.t("Недостаточно памяти для страницы")));
                            } catch (LinkageError e) {
                                reject(
                                        request,
                                        new IOException(
                                                I18n.t(
                                                        "Библиотека сканера недоступна. Установите"
                                                                + " APK поверх текущей версии")));
                            }
                        });
            } catch (RejectedExecutionException ignored) {
                /* closed activity */
            }
        }
    }

    private void present(long epoch, Runnable task) {
        main.post(
                () -> {
                    if (!destroyed && resumed && GateSession.accepts(epoch)) {
                        try {
                            task.run();
                        } catch (Exception e) {
                            error(e);
                        }
                    }
                });
    }

    private JSONObject act(String action, JSONObject a, long epoch) throws Exception {
        String id = a.optString("id"), page = a.optString("page");
        switch (action) {
            case "suryaTerms":
                {
                    StringBuilder text = new StringBuilder();
                    for (String name : new String[] {"Surya-community.txt", "Surya-weights.txt"}) {
                        if (text.length() > 0) text.append("\n\n────────────────────\n\n");
                        try (InputStream in = getAssets().open("notices/" + name)) {
                            text.append(
                                    new String(
                                            dev.pocketllama.core.TextAttachment.readLimited(
                                                    in, 64000),
                                            java.nio.charset.StandardCharsets.UTF_8));
                        }
                    }
                    return object("text", text.toString());
                }
            case "list":
                store.recover();
                String query = a.optString("query");
                return docs.list(
                        query.substring(0, Math.min(200, query.length())), a.optInt("limit", 100));
            case "detail":
                {
                    store.recover();
                    JSONObject detail = docs.detail(id);
                    selected = detail.getJSONObject("document").getString("id");
                    JSONObject models = new SuryaAssets(this).status();
                    for (String engine : new String[] {PhotoStore.OPEN, PhotoStore.OVIS})
                        models.put(engine, new OcrModelPack(getFilesDir(), engine).status());
                    return detail.put("model", models);
                }
            case "page":
                member(id, page, false);
                JSONObject p = store.get(page);
                int[] dims = ScanImages.dimensions(p);
                return p.put("renderWidth", dims[0]).put("renderHeight", dims[1]);
            case "rename":
                docs.rename(id, a.optString("title"));
                return docs.detail(id);
            case "engine":
                idle(id);
                if (a.optString("engine").equals("surya") && !DistributionConfig.surya(this))
                    throw new IOException(I18n.t("Расширенный OCR недоступен в этой сборке"));
                docs.engine(id, a.optString("engine"));
                return docs.detail(id);
            case "reorder":
                idle(id);
                docs.reorder(id, a.getJSONArray("pages"));
                return docs.detail(id);
            case "edit":
                member(id, page, true);
                store.edit(page, a.optString("text"));
                return object("ok", true);
            case "rotate":
                member(id, page, true);
                store.rotate(page);
                docs.dirty(id);
                return object("ok", true);
            case "scan":
                member(id, page, true);
                store.scan(page, a.getJSONArray("corners"), a.optString("filter", "color"));
                docs.dirty(id);
                return object("ok", true);
            case "detect":
                member(id, page, true);
                Bitmap b = PhotoImages.decode(store.image(page, false), 900);
                try {
                    double[] q = DocumentEdges.detect(b);
                    return object(
                            "found",
                            q != null,
                            "corners",
                            ScanGeometry.json(q == null ? ScanGeometry.full() : q));
                } finally {
                    b.recycle();
                }
            case "deletePage":
                member(id, page, true);
                docs.removePage(id, page);
                return docs.detail(id);
            case "delete":
                idle(id);
                docs.delete(id);
                selected = "";
                return object("ok", true);
            case "process":
            case "details":
                if (importing) throw new IOException(I18n.t("Дождитесь импорта страниц"));
                return jobs.start(idle(id), action, a, epoch);
            case "cancel":
                startService(new Intent(this, OcrService.class).setAction(OcrService.CANCEL));
                break;
            case "camera":
                if (!id.isEmpty()) idle(id);
                present(
                        epoch,
                        () ->
                                startActivityForResult(
                                        new Intent(this, PhotoCameraActivity.class)
                                                .putExtra("id", id),
                                        30));
                break;
            case "import":
                if (!id.isEmpty()) idle(id);
                importDocument = id;
                present(
                        epoch,
                        () ->
                                startActivityForResult(
                                        new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                                .setType("*/*")
                                                .putExtra(
                                                        Intent.EXTRA_MIME_TYPES,
                                                        new String[] {"image/*", "application/pdf"})
                                                .addCategory(Intent.CATEGORY_OPENABLE)
                                                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                                                .putExtra(Intent.EXTRA_LOCAL_ONLY, true),
                                        31));
                break;
            case "export":
                exportPicker(epoch, id, a.optString("format"));
                break;
            case "copy":
                copy(epoch, id, page);
                break;
            case "back":
                present(epoch, this::finish);
                break;
            default:
                throw new IOException(I18n.t("Неизвестное действие"));
        }
        return object("ok", true);
    }

    private void exportPicker(long epoch, String id, String format) throws Exception {
        JSONObject doc = idle(id);
        if (!Arrays.asList("pdf", "txt", "md", "json", "xlsx").contains(format))
            throw new IOException(I18n.t("Неизвестный формат экспорта"));
        exportDocument = id;
        exportFormat = format;
        String title =
                doc.optString("title", I18n.t("Документ"))
                        .replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        String mime =
                format.equals("pdf")
                        ? "application/pdf"
                        : format.equals("xlsx")
                                ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                                : format.equals("json") ? "application/json" : "text/plain";
        present(
                epoch,
                () ->
                        startActivityForResult(
                                new Intent(Intent.ACTION_CREATE_DOCUMENT)
                                        .setType(mime)
                                        .addCategory(Intent.CATEGORY_OPENABLE)
                                        .putExtra(Intent.EXTRA_TITLE, title + "." + format),
                                32));
    }

    private void copy(long epoch, String id, String page) throws Exception {
        JSONObject doc = docs.get(id);
        JSONArray pages = doc.getJSONArray("pages");
        if (!page.isEmpty()) {
            ScanJobs.requireMember(doc, page);
            pages = new JSONArray().put(page);
        }
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < pages.length(); i++) {
            if (text.length() > 0) text.append("\n\n");
            JSONObject p = store.metadata(pages.getString(i), true);
            if (p == null) throw new IOException(I18n.t("Фото не найдено"));
            text.append(p.optString("text"));
            if (text.length() > 200000)
                throw new IOException(
                        I18n.t("Текст слишком большой для буфера. Экспортируйте TXT"));
        }
        present(
                epoch,
                () -> {
                    ClipData clip =
                            ClipData.newPlainText(I18n.t("Pocket · документ"), text.toString());
                    PersistableBundle extras = new PersistableBundle();
                    extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                    clip.getDescription().setExtras(extras);
                    getSystemService(ClipboardManager.class).setPrimaryClip(clip);
                });
    }

    private JSONObject idle(String id) throws Exception {
        JSONObject doc = docs.get(id);
        if (doc.optString("state").equals("processing"))
            throw new IOException(I18n.t("Сначала остановите распознавание документа"));
        return doc;
    }

    private void member(String id, String page, boolean edit) throws Exception {
        ScanJobs.requireMember(edit ? idle(id) : docs.get(id), page);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (deferResult(() -> onActivityResult(request, result, data))) return;
        if (result != RESULT_OK || data == null) return;
        if (request == 30) {
            String id = data.getStringExtra("id");
            if (id != null) {
                selected = id;
                emit("open", object("id", id));
            }
        }
        long epoch = GateSession.epoch();
        if (request == 31) {
            List<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) {
                ClipData clip = data.getClipData();
                for (int i = 0;
                        i < Math.min(DocumentStore.MAX_PAGES + 1, clip.getItemCount());
                        i++) {
                    Uri uri = clip.getItemAt(i).getUri();
                    if (uri != null) uris.add(uri);
                }
            } else if (data.getData() != null) uris.add(data.getData());
            if (uris.isEmpty()) return;
            String target = importDocument;
            importing = true;
            emit("importing", object("active", true));
            io.execute(() -> importPages(epoch, target, uris));
        }
        if (request == 32 && data.getData() != null && !exportDocument.isEmpty()) {
            Uri uri = data.getData();
            String id = exportDocument, format = exportFormat;
            exportDocument = "";
            exporting = true;
            emit("exporting", object("active", true));
            io.execute(() -> export(epoch, id, format, uri));
        }
    }

    private void importPages(long epoch, String target, List<Uri> uris) {
        String document = target;
        try {
            GateSession.requireOpen(epoch);
            if (document.isEmpty())
                document = new DocumentStore(this, OcrModels.selected(this)).create();
            else idle(document);
            new PageImporter(
                            this,
                            store,
                            docs,
                            document,
                            n -> emit("importing", object("active", true, "count", n)))
                    .add(uris);
        } catch (Exception e) {
            error(e);
        } catch (OutOfMemoryError e) {
            error(
                    new IOException(
                            I18n.t("Недостаточно памяти. Уже импортированные страницы сохранены")));
        } finally {
            importing = false;
            selected = document;
            emit("importing", object("active", false));
            if (!document.isEmpty()) emit("open", object("id", document));
        }
    }

    private void export(long epoch, String id, String format, Uri uri) {
        boolean opened = false;
        try {
            GateSession.requireOpen(epoch);
            idle(id);
            try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException(I18n.t("Не удалось открыть файл"));
                opened = true;
                GateSession.requireOpen(epoch);
                ScanExports.write(this, id, format, out);
            }
            emit("exported", object("format", format));
        } catch (Exception | OutOfMemoryError e) {
            // Only a partial file created by this export can need cleanup.
            if (opened)
                try {
                    getContentResolver().delete(uri, null, null);
                } catch (Exception ignored) {
                }
            error(
                    new IOException(
                            I18n.t(
                                    "Экспорт не завершён. Повторите после освобождения памяти или"
                                            + " выберите другой файл")));
        } finally {
            exporting = false;
            emit("exporting", object("active", false));
        }
    }

    private void reply(String request, JSONObject value) {
        emit("reply", object("request", request, "value", value));
    }

    private void reject(String request, Exception e) {
        emit("reply", object("request", request, "error", useful(e)));
    }

    private void error(Exception e) {
        emit("error", object("message", useful(e)));
    }

    private static String useful(Exception e) {
        return e instanceof IOException || e instanceof IllegalArgumentException
                ? I18n.status(e.getMessage())
                : I18n.t(
                        "Не удалось открыть защищённые данные. Повторите действие; не удаляйте"
                                + " приложение.");
    }

    private void emit(String type, JSONObject data) {
        if (destroyed || !ready) return;
        String script = UiMessage.Receiver.PHOTOS.script(type, data);
        long epoch = GateSession.epoch();
        main.post(
                () -> {
                    if (destroyed) return;
                    if (GateSession.accepts(epoch) || "pause".equals(type))
                        web.evaluateJavascript(script, null);
                    else if ("boot".equals(type)) pendingBoot = true;
                });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!secureInitialized() || !GateSession.isOpen()) return;
        resumed = true;
        if (web != null) {
            web.onResume();
            UiHost.syncLanguage(web);
        }
        if (pendingBoot) boot();
        emit("resume", object("importing", importing, "exporting", exporting));
    }

    @Override
    protected void onVaultLocked() {
        if (web != null && ready) web.evaluateJavascript(UiMessage.Receiver.PHOTOS.lock(), null);
    }

    @Override
    protected void onPause() {
        resumed = false;
        if (secureInitialized()) {
            emit("pause", new JSONObject());
            if (web != null) web.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putString("id", selected);
        b.putString("importDocument", importDocument);
        b.putString("exportDocument", exportDocument);
        b.putString("exportFormat", exportFormat);
    }

    private void navigateBack() {
        if (web == null) {
            finish();
            return;
        }
        long epoch = GateSession.epoch();
        web.evaluateJavascript(
                "window.PhotoBack?window.PhotoBack():false",
                v -> {
                    if (!destroyed && GateSession.accepts(epoch) && "false".equals(v)) finish();
                });
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        io.shutdown();
        if (web != null) {
            web.removeJavascriptInterface("Photos");
            web.clearCache(true);
            web.destroy();
        }
        super.onDestroy();
    }
}
