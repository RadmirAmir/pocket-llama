package dev.pocketllama.voice;

import static dev.pocketllama.UiMessage.object;

import android.Manifest;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.*;
import android.webkit.*;
import android.widget.FrameLayout;

import dev.pocketllama.*;
import dev.pocketllama.core.*;
import dev.pocketllama.models.TinyAsrModels;
import dev.pocketllama.photo.PhotoStore;
import dev.pocketllama.photo.OcrModels;
import dev.pocketllama.rag.RagAssets;
import dev.pocketllama.rag.RagManager;
import dev.pocketllama.security.AudioSource;
import dev.pocketllama.security.GateSession;
import dev.pocketllama.security.Vault;
import dev.pocketllama.tts.PokkaPlayer;
import dev.pocketllama.tts.VoiceEnrollment;
import dev.pocketllama.tts.VoiceProfiles;
import dev.pocketllama.video.*;

import org.json.*;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/** Presentation shell only. Audio, inference, persistence and foreground work remain native. */
public final class VoiceActivity extends dev.pocketllama.security.SecureActivity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor(),
            files = Executors.newSingleThreadExecutor();
    private VoiceStore store;
    private ConfigStore config;
    private WebView web;
    private FrameLayout root;
    private PokkaPlayer speech;
    private VoiceProfiles voices;
    private VoiceEnrollment enrollment;
    private String microphoneRequest = "";
    private volatile boolean destroyed, ready, resumed;
    private volatile String selection = "";
    private String exportId = "", exportFormat = "md", permissionRequest = "";
    private VoiceQueries queries;
    private StudioModels models;
    private StudioJobs jobs;
    private RecordingPlayer playback;
    private boolean pendingBoot, bootSent, reporting, personalVideo, tinyAsr, isPlay = true;
    private Exception bootFailure;
    private JSONObject pendingLinkedVideo;
    private StudioJobs.Asr pendingAudio;
    private volatile RagManager embeddingTask;
    private volatile JSONObject embeddingProgress;
    private final ExecutorService embeddings = Executors.newSingleThreadExecutor();
    private long audioVersion;

    // The recorder notifies us of transitions. Only sample the changing waveform or playback head.
    private final Runnable pulse = this::updateMeters;
    private final Runnable recordingChanged = () -> main.post(this::wakeMeters);

    private void wakeMeters() {
        main.removeCallbacks(pulse);
        if (visible() && ready) main.post(pulse);
    }

    private boolean visible() {
        return resumed && !destroyed && GateSession.isOpen();
    }

    private void updateMeters() {
        if (!visible() || !ready) return;
        JSONObject j =
                object(
                        "recording",
                        VoiceState.recording,
                        "paused",
                        VoiceState.paused,
                        "id",
                        VoiceState.id,
                        "level",
                        VoiceState.level,
                        "liveText",
                        VoiceState.liveText,
                        "samples",
                        VoiceState.samples,
                        "playing",
                        false,
                        "position",
                        0,
                        "duration",
                        0);
        boolean playing = playback.appendStatus(j);
        emit("pulse", j);
        if (playing || VoiceState.recording && !VoiceState.paused) main.postDelayed(pulse, 120);
    }

    private void initializeStores() {
        try {
            isPlay = DistributionConfig.isPlay(getApplicationContext());
            personalVideo = isPlay && PersonalVideo.available(getApplicationContext());
            tinyAsr = TinyAsrModels.available(getApplicationContext());
            reporting = FeedbackReporter.available(getApplicationContext());
            ModelImporter.cleanInterruptedImports(getApplicationContext());
            store = new VoiceStore(this);
            queries = new VoiceQueries(store, LocalSummary.version(true));
            models = new StudioModels(this, store, config);
            jobs = new StudioJobs(this, store, config, () -> ModelImporter.current() != null);
            store.recover(this, SummaryService.speechAlive(this));
            dev.pocketllama.photo.LegacyScannerCache.clean(getFilesDir());
        } catch (Exception e) {
            bootFailure = e;
        }
    }

    @Override
    protected void onSecureCreate(Bundle state) {
        secureBack(this::navigateBack);
        config = new ConfigStore(this);
        io.execute(this::initializeStores);
        playback =
                new RecordingPlayer(
                        this,
                        io,
                        recording ->
                                new AudioSource(
                                        new PcmFile(
                                                VoiceStore.audio(this, recording),
                                                false,
                                                Vault.key(this))),
                        new RecordingPlayer.Listener() {
                            public boolean visible() {
                                return VoiceActivity.this.visible();
                            }

                            public void changed() {
                                wakeMeters();
                            }

                            public void failed(Exception e) {
                                error(e);
                            }

                            public void ended(String id) {
                                emit("playbackEnd", object("id", id));
                            }
                        });
        voices = new VoiceProfiles(Vault.root(this), () -> Vault.key(this));
        enrollment =
                new VoiceEnrollment(
                        this,
                        voices,
                        (id, status, progress, level, error) -> {
                            root.setKeepScreenOn(
                                    !"failed".equals(status) && !"ready".equals(status));
                            emit(
                                    "voiceProfile",
                                    object(
                                            "id",
                                            id,
                                            "state",
                                            status,
                                            "progress",
                                            progress,
                                            "level",
                                            level,
                                            "needsPreview",
                                            "ready".equals(status) && voices.needsPreview(id),
                                            "error",
                                            error));
                        });
        speech =
                new PokkaPlayer(
                        this,
                        voices,
                        (ticket, status, part, total, error) -> {
                            if (root != null)
                                root.setKeepScreenOn(
                                        "playing".equals(status) || "loading".equals(status));
                            emit(
                                    "speech",
                                    object(
                                            "ticket", ticket, "state", status, "part", part,
                                            "total", total, "error", error));
                        });
        if (state != null) {
            selection = state.getString("selection", "");
            if (state.containsKey("pendingAudioEngine"))
                pendingAudio = new StudioJobs.Asr(
                        state.getString("pendingAudioEngine"), state.getString("pendingAudioLanguage"));
            exportId = state.getString("exportId", "");
            exportFormat = state.getString("exportFormat", "md");
        } else {
            String source = getIntent().getStringExtra("id");
            if (source != null && source.matches("[a-f0-9-]{36}")) selection = source;
        }
        root = new FrameLayout(this);
        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        UiHost.attach(this, root, web);
        web.addJavascriptInterface(new Bridge(), "Studio");
        web.loadUrl(UiHost.ORIGIN + "studio.html");
    }

    private void sendBoot() {
        if (destroyed) return;
        pendingBoot = true;
        if (!visible() || !ready) return;
        pendingBoot = false;
        Intent intent = getIntent();
        boolean source = intent.hasExtra("sourceStart");
        String openId = source || VoiceState.id.isEmpty() ? selection : VoiceState.id;
        emit(
                "boot",
                object(
                        "selection",
                        openId,
                        "reporting",
                        reporting,
                        "isPlay",
                        isPlay,
                        "tinyAsr",
                        tinyAsr,
                        "personalVideo",
                        personalVideo,
                        "screen",
                        intent.getStringExtra("screen"),
                        "knowledgeSource",
                        source,
                        "sourceStart",
                        intent.getLongExtra("sourceStart", 0),
                        "sourceSummary",
                        intent.getBooleanExtra("sourceSummary", false)));
        bootSent = true;
        if (bootFailure != null) error(bootFailure);
        wakeMeters();
        consumeSharedLink();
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
            return UiHost.appearance(VoiceActivity.this);
        }

        @JavascriptInterface
        public String speechPreferences() {
            if (!GateSession.isOpen()) return "{}";
            SharedPreferences prefs = getSharedPreferences("interface", MODE_PRIVATE);
            return object(
                            "hasVoice",
                            voices.available(),
                            "voice",
                            prefs.getString("speechVoice", "f"),
                            "engine",
                            prefs.getString("speechEngine", "auto"),
                            "language",
                            prefs.getString("speechLanguage", "auto"),
                            "speed",
                            prefs.getInt("speechSpeed", 100) / 100.0)
                    .toString();
        }

        @JavascriptInterface
        public void ready() {
            if (destroyed) return;
            ready = true;
            try {
                io.execute(() -> main.post(VoiceActivity.this::sendBoot));
            } catch (RejectedExecutionException ignored) {
                /* already destroyed */
            }
        }

        @JavascriptInterface
        public void call(String request, String action, String payload) {
            if (destroyed
                    || action == null
                    || request == null
                    || request.length() > 80
                    || payload == null
                    || payload.length() > 100000) return;
            long epoch = GateSession.epoch();
            if (!GateSession.accepts(epoch)) {
                reject(request, new SecurityException("Введите код входа"));
                return;
            }
            try {
                JSONObject args = new JSONObject(payload);
                main.post(
                        () -> {
                            if (destroyed) return;
                            try {
                                GateSession.requireOpen(epoch);
                                dispatch(request, action, args);
                            } catch (Exception e) {
                                reject(request, e);
                            }
                        });
            } catch (Exception e) {
                reject(request, e);
            }
        }
    }

    @FunctionalInterface
    private interface Present<T> {
        void accept(T value) throws Exception;
    }

    /** Pull data on the serial worker, then re-check authorization before showing native UI. */
    private <T> void prepare(String request, Callable<T> read, Present<T> present) {
        long epoch = GateSession.epoch();
        io.execute(
                () -> {
                    try {
                        GateSession.requireOpen(epoch);
                        if (destroyed) return;
                        T value = read.call();
                        main.post(
                                () -> {
                                    if (destroyed) return;
                                    try {
                                        GateSession.requireOpen(epoch);
                                        if (!resumed)
                                            throw new IOException(I18n.t("Введите код входа"));
                                        present.accept(value);
                                        reply(request, object("ok", true));
                                    } catch (Exception e) {
                                        reject(request, e);
                                    }
                                });
                    } catch (Exception e) {
                        reject(request, e);
                    }
                });
    }

    private void enqueue(String request, Callable<JSONObject> task) {
        long epoch = GateSession.epoch();
        io.execute(
                () -> {
                    try {
                        GateSession.requireOpen(epoch);
                        if (destroyed) return;
                        JSONObject result = task.call();
                        GateSession.requireOpen(epoch);
                        reply(request, result);
                    } catch (Exception e) {
                        reject(request, e);
                    }
                });
    }

    private JSONObject data(String action, JSONObject a) throws Exception {
        if (store == null) throw new IOException(I18n.t("Хранилище ещё открывается"));
        String id = a.optString("id");
        switch (action) {
            case "snapshot":
                {
                    JSONObject result =
                            object(
                                    "recording",
                                    VoiceState.recording,
                                    "recordId",
                                    VoiceState.id,
                                    "busy",
                                    PhotoStore.busy(this) || store.anyBusy(),
                                    "importing",
                                    ModelImporter.current() != null);
                    if (a.optBoolean("library"))
                        result.put(
                                "library",
                                queries.library(
                                        a.optString("query"),
                                        a.optInt("limit", 100),
                                        a.optInt("offset")));
                    if (!id.isEmpty()) {
                        JSONObject meeting = queries.meeting(id, a.optString("summaryTag"));
                        // Only on a full transcript detail read. Status ticks must not decrypt
                        // settings, enumerate model files or re-open the model catalogue.
                        if (meeting.has("names") && meeting.optInt("asr_done") != 0)
                            meeting.put("hasSummaryModel", models.hasSummaryModel());
                        result.put("meeting", meeting);
                    }
                    return result;
                }
            case "turns":
                return queries.turns(id, a.optString("query"), a.optInt("offset"));
            case "sourceTurns":
                return a.has("index")
                        ? queries.citation(id, a.getInt("index"))
                        : queries.sourceTurns(id, a.optLong("start"));
            case "rename":
                {
                    String title = a.optString("title").trim();
                    if (title.isEmpty()) throw new IOException(I18n.t("Введите название записи"));
                    store.rename(id, title);
                    return object("ok", true);
                }
            case "name":
                editable(id);
                store.name(id, bounded(a.optInt("speaker"), 0, 12), a.optString("name").trim());
                return object("ok", true);
            case "edit":
                editable(id);
                store.editTurn(
                        id,
                        a.getInt("index"),
                        bounded(a.optInt("speaker"), 0, 12),
                        a.optString("text").trim());
                return object("ok", true);
            case "delete":
                {
                    if (ModelImporter.current() != null)
                        throw new IOException(I18n.t("Дождитесь завершения импорта"));
                    store.delete(this, id);
                    main.post(
                            () -> {
                                playback.remove(id);
                            });
                    return object("ok", true);
                }
            case "cancel":
                jobs.cancel(id);
                break;
            case "process":
                requireVisible();
                jobs.process(id, a);
                break;
            case "summarize":
                requireVisible();
                jobs.summarize(
                        id, a.optBoolean("restart"), a.optBoolean(SummaryService.HIGHLIGHTS));
                break;
            case "config":
                JSONObject settings = models.handle(action, a);
                if (a.optBoolean("modelHub")) {
                    // Avoid touching OCR or embedding state on library, player and video reads.
                    try {
                        settings.put("ocr", OcrModels.status(this));
                    } catch (Exception e) {
                        settings.put("ocr", object("unavailable", true));
                    }
                    try {
                        JSONObject search = RagManager.modelStatus(this);
                        JSONObject progress = embeddingProgress;
                        if (embeddingTask != null && progress != null)
                            search.put("progress", progress).put("working", true);
                        settings.put("embedding", search);
                    } catch (Exception e) {
                        settings.put("embedding", object("unavailable", true));
                    }
                }
                return settings;
            case "ocrInstall":
                requireVisible();
                if (!Boolean.TRUE.equals(a.opt("confirmed"))) throw new SecurityException();
                OcrModels.install(this, id);
                break;
            case "ocrCancel":
                OcrModels.cancel(id);
                break;
            case "ocrSelect":
                requireVisible();
                OcrModels.select(this, id);
                break;
            case "ocrRemove":
                requireVisible();
                OcrModels.remove(this, id);
                break;
            case "videoRoute": {
                String url = a.getString("url");
                if (a.has("youtubeReference")) {
                    return object("download", isPlay && VideoUrl.isPublisherMedia(url)
                            && PlayVideoPolicy.canDownload(url)
                            && VideoUrl.youtube(VideoUrl.parse(a.getString("youtubeReference"))) != null);
                }
                return object("download", PersonalVideo.downloadUrl(this, VideoUrl.parse(url)) != null);
            }
            case "importVideo":
                {
                    requireVisible();
                    JSONObject created = jobs.video(a);
                    selection = created.getString("id");
                    return created;
                }
            case "downloadModel":
                {
                    String entry = models.downloadId(a);
                    requireVisible();
                    jobs.download(entry);
                    break;
                }
            case "startServer":
                requireVisible();
                jobs.startServer();
                break;
            default:
                return models.handle(action, a);
        }
        return object("ok", true);
    }

    private void requireVisible() throws IOException {
        if (!visible()) throw new IOException(I18n.t("Введите код входа"));
    }

    private static final Set<String> INTERRUPTS_AUDIO =
            new HashSet<>(
                    Arrays.asList(
                            "play",
                            "seek",
                            "record",
                            "process",
                            "summarize",
                            "importAudio",
                            "importVideo",
                            "linkVideoFile",
                            "startServer",
                            "lock"));

    private void dispatch(String request, String action, JSONObject a) throws Exception {
        String id = a.optString("id");
        if (INTERRUPTS_AUDIO.contains(action)) {
            requireVisible();
            cancelProfile();
            speech.stop();
        }
        switch (action) {
            case "report":
                requireVisible();
                String surface = a.getString("surface");
                if (!reporting || a.length() != 1) throw new IllegalArgumentException("report");
                prepare(
                        request,
                        () -> FeedbackReporter.studio(getApplicationContext(), surface),
                        form -> showSecureDialog(form.dialog(this, files, GateSession.epoch())));
                return;
            case "voiceProfile":
                voiceProfile(request, a);
                return;
            case "speech":
                speechControl(request, a);
                return;
            case "record":
                requestRecording(request);
                return;
            case "pauseRecord":
                command(RecorderService.class, RecorderService.PAUSE, id);
                break;
            case "stopRecord":
                command(RecorderService.class, RecorderService.STOP, id);
                break;
            case "leavePlayback":
                playback.leave(id);
                break;
            case "play":
                playback.toggle(id, a);
                break;
            case "seek":
                playback.seek(id, a.optLong("position"));
                break;
            case "speed":
                playback.speed(a.optDouble("value", 1));
                break;
            case "openYoutubeStudio":
                requireVisible();
                if (!isPlay || a.length() != 0) throw new SecurityException();
                // Only launch the official editor. Never pass a link, document grant or vault data.
                try {
                    startActivity(new Intent(Intent.ACTION_MAIN)
                            .addCategory(Intent.CATEGORY_LAUNCHER)
                            .setPackage("com.google.android.apps.youtube.creator")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (ActivityNotFoundException | SecurityException unavailable) {
                    openUrl("https://support.google.com/youtube/answer/56100?co=GENIE.Platform%3DAndroid&hl="
                            + ("ru".equals(I18n.language()) ? "ru" : "en"));
                }
                break;
            case "openVideo":
                prepare(
                        request,
                        () -> VideoUrl.at(store.videoUrl(id), a.optLong("position")),
                        this::openUrl);
                return;
            case "linkVideoFile":
            case "importAudio":
                boolean linkFile = "linkVideoFile".equals(action);
                if (linkFile && (!isPlay || !Boolean.TRUE.equals(a.opt("authorized"))))
                    throw new SecurityException();
                prepare(
                        request,
                        () -> {
                            jobs.requireIdle();
                            if (linkFile) {
                                if (a.has("youtubeReference") || a.has("saveMp4"))
                                    throw new IllegalArgumentException();
                                VideoUrl.parse(a.getString("url"));
                            }
                            return jobs.recognition(a);
                        },
                        choice -> {
                            pendingLinkedVideo = linkFile ? a : null;
                            pendingAudio = linkFile ? null : choice;
                            startActivityForResult(
                                    new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                            .setType("*/*")
                                            .addCategory(Intent.CATEGORY_OPENABLE)
                                            .putExtra(
                                                    Intent.EXTRA_MIME_TYPES,
                                                    new String[] {"audio/*", "video/*"}),
                                    linkFile ? 14 : 10);
                        });
                return;
            case "export":
                prepare(
                        request,
                        () -> store.title(id),
                        title -> showExport(id, title, a.optString("format", "md")));
                return;
            case "tinyAsrSource":
                if (!tinyAsr) throw new SecurityException();
                prepare(request, () -> null, unused -> startActivityForResult(
                        new Intent(Intent.ACTION_CREATE_DOCUMENT)
                                .setType("application/zip")
                                .addCategory(Intent.CATEGORY_OPENABLE)
                                .putExtra(Intent.EXTRA_TITLE, "TinyASR-source.zip"), 79));
                return;
            case "searchSources":
                if (!isPlay) throw new SecurityException();
                prepare(request, () -> null, unused -> startActivityForResult(
                        new Intent(Intent.ACTION_CREATE_DOCUMENT)
                                .setType("application/zip")
                                .addCategory(Intent.CATEGORY_OPENABLE)
                                .putExtra(Intent.EXTRA_TITLE, "PocketLlama-search-source.zip"), 15));
                return;
            case "privacy":
                if (!isPlay) throw new SecurityException();
                prepare(request, this::readPolicy,
                        body -> showDocument(I18n.t("Политика конфиденциальности"), body, 16));
                return;
            case "licenses":
                prepare(request, this::readNotices, this::showNotices);
                return;
            case "catalogueSource":
                prepare(request, () -> models.source(id), this::openUrl);
                return;
            case "importModel":
                prepare(
                        request,
                        () -> {
                            models.requireIdleModels();
                            return null;
                        },
                        unused -> {
                            startActivityForResult(
                                    new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                            .addCategory(Intent.CATEGORY_OPENABLE)
                                            .setType("*/*"),
                                    a.optBoolean("projector") ? 13 : 12);
                        });
                return;
            case "ocrSource":
                prepare(request, () -> OcrModels.source(id), this::openUrl);
                return;
            case "embeddingSource":
                prepare(request, () -> RagManager.modelStatus(this).getString("downloadSource"), this::openUrl);
                return;
            case "embeddingDownload":
            case "embeddingImport":
                prepare(request, () -> RagAssets.terms(this),
                        terms -> embeddingTerms(terms, "embeddingImport".equals(action)));
                return;
            case "embeddingRemove":
                startEmbedding("remove", null);
                break;
            case "embeddingCancel":
                RagManager task = embeddingTask;
                if (task != null) task.cancel();
                break;
            case "pauseModelDownload":
                startService(
                        new Intent(this, dev.pocketllama.models.ModelDownloadService.class)
                                .setAction(dev.pocketllama.models.ModelDownloadService.PAUSE)
                        .putExtra("id", id));
                break;
            case "stopServer":
                startService(
                        new Intent(this, InferenceService.class).setAction(InferenceService.STOP));
                break;
            case "copy":
                copyText(a.optString("text"));
                break;
            case "copyTranscript":
                prepare(request, () -> VoiceExport.transcript(store, id), this::copyText);
                return;
            case "copyApiKey":
                if (isPlay) throw new SecurityException();
                prepare(request, config::apiKey, key -> copyText("API key", key));
                return;
            case "notes":
                startActivity(new Intent(this, dev.pocketllama.notes.NotesActivity.class));
                break;
            case "photos":
                startActivity(new Intent(this, dev.pocketllama.photo.PhotoActivity.class));
                break;
            case "pinTimeout":
                {
                    if (!resumed || destroyed || !(a.get("seconds") instanceof Integer))
                        throw new IOException(I18n.t("Не удалось изменить время блокировки"));
                    dev.pocketllama.security.PocketApp.setPinTimeout(this, a.getInt("seconds"));
                    break;
                }
            case "security":
                startActivity(
                        new Intent(this, dev.pocketllama.security.LockActivity.class)
                                .putExtra("change", true));
                break;
            case "lock":
                lockNow();
                break;
            case "chat":
                startActivity(new Intent(this, ChatActivity.class));
                break;
            case "theme":
                UiHost.appearance(this, root, web, a.optString("value", "auto"));
                break;
            case "language":
                prepare(
                        request,
                        () -> {
                            I18n.setLanguage(a.getString("value"));
                            return I18n.language();
                        },
                        value -> {
                            getIntent().putExtra("screen", "settings");
                            main.postDelayed(
                                    () -> {
                                        if (!destroyed && resumed && GateSession.isOpen())
                                            UiHost.syncLanguage(web);
                                    },
                                    100);
                        });
                return;
            default:
                if ("detail".equals(action) && playback.holds(id)) wakeMeters();
                enqueue(request, () -> data(action, a));
                return;
        }
        reply(request, object("ok", true));
    }

    private void embeddingTerms(String terms, boolean importing) {
        long epoch = GateSession.epoch();
        android.widget.TextView text = new android.widget.TextView(this);
        text.setText(terms);
        text.setTextSize(14);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        text.setPadding(pad, pad, pad, pad);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(text);
        showSecureDialog(new android.app.AlertDialog.Builder(this)
                .setTitle(I18n.t("EmbeddingGemma · условия модели"))
                .setView(scroll)
                .setNegativeButton(I18n.t("Отмена"), null)
                .setPositiveButton(importing ? I18n.t("Принять и выбрать файл") : I18n.t("Принять и скачать"),
                        (dialog, which) -> {
                            if (!visible() || !GateSession.accepts(epoch)) return;
                            try {
                                if (importing) startActivityForResult(
                                        new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                                .addCategory(Intent.CATEGORY_OPENABLE)
                                                .setType("*/*"), 16);
                                else startEmbedding("download", null);
                            } catch (Exception e) { error(e); }
                        }).create());
    }

    private void startEmbedding(String mode, Uri uri) throws IOException {
        if (embeddingTask != null || RagManager.busy())
            throw new IOException(I18n.t("База знаний уже обновляется"));
        long epoch = GateSession.epoch();
        RagManager task = new RagManager(this,
                () -> {
                    if (destroyed || !GateSession.accepts(epoch)) throw new InterruptedException();
                },
                progress -> embeddingProgress = progress);
        embeddingProgress = object("stage", mode, "done", 0, "total", -1);
        embeddingTask = task;
        emit("configChanged", new JSONObject());
        embeddings.execute(() -> {
            try {
                GateSession.requireOpen(epoch);
                if ("remove".equals(mode)) task.removeModel();
                else {
                    RagAssets.accept(this);
                    if ("download".equals(mode)) task.download();
                    else task.importModel(uri);
                }
                if (GateSession.accepts(epoch))
                    emit("toast", object("message", "remove".equals(mode)
                            ? I18n.t("Модель удалена") : I18n.t("Модель поиска готова")));
            } catch (Exception e) {
                if (GateSession.accepts(epoch) && !(e instanceof InterruptedException)) error(e);
            } finally {
                embeddingProgress = null;
                embeddingTask = null;
                if (GateSession.accepts(epoch)) emit("configChanged", new JSONObject());
            }
        });
    }

    private void openUrl(String url) {
        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
    }

    private void requestRecording(String request) throws Exception {
        if (!permissionRequest.isEmpty() || !microphoneRequest.isEmpty())
            throw new IOException(I18n.t("Сначала завершите текущую задачу"));
        ArrayList<String> permissions = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED)
            permissions.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 33
                && !getSharedPreferences("interface", MODE_PRIVATE)
                        .getBoolean("notificationsAsked", false)
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS);
            getSharedPreferences("interface", MODE_PRIVATE)
                    .edit()
                    .putBoolean("notificationsAsked", true)
                    .apply();
        }
        if (!permissions.isEmpty()) {
            permissionRequest = request;
            requestPermissions(permissions.toArray(new String[0]), 40);
            return;
        }
        beginRecord(request);
    }

    private void beginRecord(String request) {
        playback.close();
        enqueue(
                request,
                () -> {
                    requireVisible();
                    JSONObject result = jobs.record();
                    selection = result.getString("id");
                    return result;
                });
    }

    private void command(Class<?> service, String action, String id) {
        startService(new Intent(this, service).setAction(action).putExtra("id", id));
    }

    private void editable(String id) throws Exception {
        if (store.anyBusy() || !store.transcribed(id))
            throw new IOException(I18n.t("Исправления доступны после завершения распознавания"));
    }

    private void speechControl(String request, JSONObject a) throws Exception {
        if (!visible()) throw new IOException(I18n.t("Откройте приложение для озвучки"));
        String command = a.getString("command");
        String id = a.optString("id");
        boolean clip = "clip".equals(command);
        if (clip || "start".equals(command)) {
            long version = ++audioVersion;
            prepare(
                    request,
                    () -> {
                        jobs.requireIdle();
                        if (clip) validateSampleSource(id);
                        if (a.optBoolean("summary")) a.put("text", store.summary(id));
                        return a;
                    },
                    args -> {
                        if (version != audioVersion) return;
                        if (enrollment.busy() || VoiceState.recording)
                            throw new IOException(I18n.t("Сначала завершите текущую задачу"));
                        playback.pause();
                        if (clip) {
                            long offset =
                                    Math.max(0, Math.min(a.optLong("position"), Integer.MAX_VALUE));
                            speech.previewClip(a.getLong("ticket"), () -> voiceSample(id, offset));
                        } else applySpeech(args);
                    });
        } else {
            if ("stop".equals(command)) audioVersion++;
            applySpeech(a);
            reply(request, object("ok", true));
        }
    }

    private void applySpeech(JSONObject a) throws Exception {
        speech.control(a);
        if (!a.has("audition")
                && ("start".equals(a.optString("command"))
                        || "speed".equals(a.optString("command")))) {
            SharedPreferences.Editor prefs = getSharedPreferences("interface", MODE_PRIVATE).edit();
            if ("start".equals(a.optString("command")))
                prefs.putString("speechVoice", a.getString("voice"))
                        .putString("speechEngine", a.optString("engine", "auto"))
                        .putString("speechLanguage", a.getString("language"));
            prefs.putInt("speechSpeed", (int) Math.round(a.optDouble("speed", 1) * 100)).apply();
        }
    }

    private void cancelProfile() {
        audioVersion++;
        if (enrollment == null) return;
        boolean capturing = enrollment.busy();
        enrollment.cancel();
        if (capturing && root != null) root.setKeepScreenOn(false);
    }

    private void validateSampleSource(String id) throws Exception {
        if (store.isVideo(id)) throw new IOException();
    }

    private byte[] voiceSample(String id, long offset) throws Exception {
        GateSession.requireOpen();
        byte[] bytes = null;
        try (PcmFile file = new PcmFile(VoiceStore.audio(this, id), false, Vault.key(this))) {
            long frames = file.samples();
            if (frames < 3L * PcmFile.RATE) throw new IOException();
            int samples = (int) Math.min(frames, 5L * PcmFile.RATE);
            long start = Math.max(0, Math.min(frames - samples, offset * PcmFile.RATE / 1000));
            bytes = new byte[2 * samples];
            if (file.readBytes(start * 2, bytes, 0, bytes.length) != bytes.length)
                throw new EOFException();
            return bytes;
        } catch (Exception | Error failure) {
            if (bytes != null) java.util.Arrays.fill(bytes, (byte) 0);
            throw failure;
        }
    }

    private void voiceProfile(String request, JSONObject a) throws Exception {
        String command = a.getString("command");
        long token = a.optLong("token");
        if ("cancel".equals(command)) {
            cancelProfile();
            reply(request, object("ok", true));
            return;
        }
        if (!resumed || destroyed) throw new IOException(I18n.t("Откройте приложение для озвучки"));
        switch (command) {
            case "permission":
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        == PackageManager.PERMISSION_GRANTED) {
                    reply(request, object("granted", true));
                } else {
                    if (!microphoneRequest.isEmpty() || !permissionRequest.isEmpty())
                        throw new IOException(I18n.t("Сначала завершите текущую задачу"));
                    microphoneRequest = request;
                    requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 41);
                }
                return;
            case "create":
                if (!a.optBoolean("consent"))
                    throw new IOException(I18n.t("Подтвердите право использовать голос"));
                if (enrollment.busy())
                    throw new IOException(I18n.t("Сначала завершите текущую задачу"));
                String id = a.optString("recording");
                if (isPlay && !id.isEmpty())
                    throw new IOException(
                            I18n.t("В версии Google Play голос можно создать только с микрофона."));
                if (id.isEmpty()
                        && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                                != PackageManager.PERMISSION_GRANTED)
                    throw new IOException(I18n.t("Разрешите доступ к микрофону"));
                long ms = Math.max(0, Math.min(a.optLong("position"), Integer.MAX_VALUE));
                speech.stop();
                long version = ++audioVersion;
                prepare(
                        request,
                        () -> {
                            jobs.requireIdle();
                            if (!id.isEmpty()) validateSampleSource(id);
                            return id;
                        },
                        sample -> {
                            if (version != audioVersion) return;
                            if (enrollment.busy() || VoiceState.recording)
                                throw new IOException(I18n.t("Сначала завершите текущую задачу"));
                            playback.pause();
                            enrollment.start(
                                    token,
                                    sample.isEmpty() ? null : () -> voiceSample(sample, ms),
                                    "pokka".equals(a.optString("engine")));
                        });
                return;
            case "save":
            case "delete":
                if (enrollment.busy())
                    throw new IOException(I18n.t("Сначала завершите текущую задачу"));
                audioVersion++;
                speech.stop();
                long epoch = GateSession.epoch();
                io.execute(
                        () -> {
                            try {
                                GateSession.requireOpen();
                                if (!resumed || destroyed || GateSession.epoch() != epoch)
                                    throw new IOException();
                                boolean save = "save".equals(command);
                                if (save) voices.accept(token);
                                else voices.delete();
                                getSharedPreferences("interface", MODE_PRIVATE)
                                        .edit()
                                        .putString("speechVoice", save ? "mine" : "f")
                                        .apply();
                                reply(request, object("ok", true));
                            } catch (Exception error) {
                                reject(
                                        request,
                                        new IOException(
                                                I18n.t("Не удалось изменить голосовой профиль")));
                            }
                        });
                return;
            default:
                throw new IOException(I18n.t("Неизвестное действие"));
        }
    }

    private void copyText(String text) {
        copyText("Pocket Llama", text);
    }

    private void copyText(String label, String text) {
        ClipData clip = ClipData.newPlainText(label, text);
        PersistableBundle extras = new PersistableBundle();
        extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
        clip.getDescription().setExtras(extras);
        getSystemService(ClipboardManager.class).setPrimaryClip(clip);
    }

    private void showExport(String id, String title, String format) throws Exception {
        if (!Arrays.asList("md", "srt", "json", "wav").contains(format))
            throw new IOException(I18n.t("Неизвестный формат"));
        String filename = title.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        showSecureDialog(
                new android.app.AlertDialog.Builder(this)
                        .setTitle(I18n.t("Экспортировать копию?"))
                        .setMessage(
                                I18n.t(
                                        "Файл будет сохранён без шифрования Pocket в выбранную вами"
                                                + " папку. Доступ к этой копии зависит от места"
                                                + " сохранения."))
                        .setNegativeButton(I18n.t("Отмена"), null)
                        .setPositiveButton(
                                I18n.t("Выбрать папку"),
                                (dialog, which) -> {
                                    if (!GateSession.isOpen()) return;
                                    exportId = id;
                                    exportFormat = format;
                                    startActivityForResult(
                                            new Intent(Intent.ACTION_CREATE_DOCUMENT)
                                                    .addCategory(Intent.CATEGORY_OPENABLE)
                                                    .setType(
                                                            format.equals("wav")
                                                                    ? "audio/wav"
                                                                    : format.equals("json")
                                                                            ? "application/json"
                                                                            : "text/plain")
                                                    .putExtra(
                                                            Intent.EXTRA_TITLE,
                                                            filename + "." + format),
                                            11);
                                })
                        .create());
    }

    private String readNotices() throws IOException {
        String[] names = getAssets().list("notices");
        StringBuilder text = new StringBuilder();
        if (names == null) return "";
        Arrays.sort(names);
        char[] buffer = new char[8192];
        for (String name : names) {
            try (Reader input =
                    new InputStreamReader(
                            getAssets().open("notices/" + name),
                            java.nio.charset.StandardCharsets.UTF_8)) {
                int n;
                text.append("\n\n===== ").append(name).append(" =====\n");
                while ((n = input.read(buffer)) != -1) {
                    text.append(buffer, 0, n);
                    if (text.length() > 2_500_000)
                        throw new IOException(I18n.t("Слишком большой файл лицензий"));
                }
            }
        }
        return text.toString();
    }

    private String readPolicy() throws Exception {
        String path = "en".equals(I18n.language()) ? "policy/en.txt" : "policy/ru.txt";
        try (InputStream input = getAssets().open(path)) {
            String policy = new String(dev.pocketllama.models.ModelCatalog.read(input, 65536),
                    java.nio.charset.StandardCharsets.UTF_8);
            JSONObject profile = DistributionConfig.get(this);
            return policy + "\n" + profile.optString("publisher") + "\n"
                    + profile.optString("supportEmail") + "\n" + profile.optString("privacyPolicyUrl");
        }
    }

    private void showNotices(String text) {
        showDocument(I18n.t("Лицензии компонентов"), text, 12);
    }

    private void showDocument(String title, String text, int size) {
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        android.widget.TextView content = new android.widget.TextView(this);
        content.setText(text);
        content.setTextSize(size);
        content.setTextIsSelectable(true);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        content.setPadding(pad, pad, pad, pad);
        scroll.addView(content);
        showSecureDialog(
                new android.app.AlertDialog.Builder(this)
                        .setTitle(title)
                        .setView(scroll)
                        .setPositiveButton(I18n.t("Закрыть"), null)
                        .create());
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        // A result from a previous unlock must never start a new recording.
        if (!secureInitialized() || !GateSession.isOpen()) return;
        long epoch = GateSession.epoch();
        if (code == 41) {
            String req = microphoneRequest;
            microphoneRequest = "";
            if (!req.isEmpty())
                main.post(
                        () ->
                                reply(
                                        req,
                                        object(
                                                "granted",
                                                resumed
                                                        && GateSession.accepts(epoch)
                                                        && checkSelfPermission(
                                                                        Manifest.permission
                                                                                .RECORD_AUDIO)
                                                                == PackageManager
                                                                        .PERMISSION_GRANTED)));
            return;
        }
        if (code == 40) {
            String req = permissionRequest;
            permissionRequest = "";
            if (req.isEmpty()) return;
            try {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED)
                    throw new IOException(
                            I18n.t(
                                    "Доступ к микрофону выключен. Разрешите его в настройках"
                                            + " Android, чтобы записать голос."));
                main.post(
                        () -> {
                            if (!GateSession.accepts(epoch)) return;
                            if (visible()) beginRecord(req);
                            else reject(req, new IOException("Введите код входа"));
                        });
            } catch (Exception e) {
                reject(req, e);
            }
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (deferResult(() -> onActivityResult(request, result, data))) return;
        JSONObject linked = request == 14 ? pendingLinkedVideo : null;
        if (request == 14) pendingLinkedVideo = null;
        StudioJobs.Asr audio = request == 10 ? pendingAudio : null;
        if (request == 10) pendingAudio = null;
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        long epoch = GateSession.epoch();
        switch (request) {
            case 16:
                try {
                    if (!"content".equals(uri.getScheme())) throw new IOException(I18n.t("Не удалось открыть файл"));
                    startEmbedding("import", uri);
                } catch (Exception e) { error(e); }
                break;
            case 79:
                if (TinyAsrModels.available(this) && "content".equals(uri.getScheme()))
                    files.execute(() -> exportSources(epoch, uri, "tinyasr/source.zip"));
                break;
            case 15:
                if (isPlay) files.execute(() -> exportSources(epoch, uri, "search/search-source.zip"));
                break;
            case 14:
            case 10:
                io.execute(
                        () -> {
                            try {
                                GateSession.requireOpen(epoch);
                                if (request == 14 && linked == null || request == 10 && audio == null)
                                    throw new IOException(I18n.t("Выберите ссылку и файл ещё раз"));
                                String title = linked == null ? jobs.audioTitle(uri) : "";
                                GateSession.requireOpen(epoch);
                                if (destroyed) return;
                                selection = linked == null ? jobs.importAudio(uri, title, audio)
                                        : jobs.video(linked, uri).getString("id");
                                emit("open", object("id", selection, "imported", true));
                            } catch (Exception e) {
                                error(e);
                            }
                        });
                break;
            case 11:
                String id = exportId, format = exportFormat;
                exportId = "";
                if (!id.isEmpty()) files.execute(() -> exportFile(epoch, uri, id, format));
                break;
            case 12:
            case 13:
                io.execute(
                        () -> {
                            try {
                                GateSession.requireOpen(epoch);
                                models.requireIdleModels();
                                if (destroyed) return;
                                ModelImporter job = ModelImporter.begin();
                                try {
                                    files.execute(() -> importModel(job, uri, request == 13));
                                } catch (RejectedExecutionException closed) {
                                    job.close();
                                    throw closed;
                                }
                                emit("configChanged", new JSONObject());
                            } catch (Exception e) {
                                error(e);
                            }
                        });
                break;
        }
    }

    private void exportSources(long epoch, Uri uri, String asset) {
        try {
            GateSession.requireOpen(epoch);
            try (InputStream input = getAssets().open(asset);
                    OutputStream output = getContentResolver().openOutputStream(uri, "wt")) {
                if (output == null) throw new IOException(I18n.t("Не удалось открыть файл"));
                byte[] buffer = new byte[65536];
                for (int n; (n = input.read(buffer)) != -1; ) {
                    GateSession.requireOpen(epoch);
                    output.write(buffer, 0, n);
                }
            }
            emit("toast", object("message", I18n.t("Файл сохранён")));
        } catch (Exception e) {
            error(e);
        }
    }

    private void exportFile(long epoch, Uri uri, String id, String format) {
        try {
            GateSession.requireOpen(epoch);
            try (VoiceStore reader = new VoiceStore(this);
                    OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException(I18n.t("Не удалось открыть файл"));
                GateSession.requireOpen(epoch);
                VoiceExport.write(this, reader, id, format, out);
            }
            emit("toast", object("message", I18n.t("Файл сохранён")));
        } catch (Exception e) {
            error(e);
        }
    }

    private void importModel(ModelImporter job, Uri uri, boolean projector) {
        try (job) {
            job.copyAndSelect(
                    getApplicationContext(),
                    uri,
                    projector,
                    p -> emit("importProgress", StudioModels.importStatus(p)));
            emit(
                    "toast",
                    object(
                            "message",
                            projector
                                    ? I18n.t("Модуль изображений добавлен")
                                    : I18n.t("Модель добавлена")));
        } catch (InterruptedIOException stopped) {
            emit("toast", object("message", I18n.t("Импорт отменён")));
        } catch (Exception e) {
            error(e);
        } finally {
            emit("configChanged", new JSONObject());
        }
    }

    private static int bounded(int n, int min, int max) {
        return Math.max(min, Math.min(max, n));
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

    private String useful(Exception e) {
        String message = I18n.status(e.getMessage());
        return message == null ? I18n.t("Не удалось выполнить действие") : message;
    }

    private void emit(String type, JSONObject data) {
        if (!ready || destroyed) return;
        long epoch = GateSession.epoch();
        String script = UiMessage.Receiver.STUDIO.script(type, data);
        main.post(
                () -> {
                    if (destroyed || web == null) return;
                    if (GateSession.accepts(epoch) || "visibility".equals(type))
                        web.evaluateJavascript(script, null);
                    else if ("boot".equals(type)) pendingBoot = true;
                });
    }

    private void navigateBack() {
        if (web == null) {
            finishAfterTransition();
            return;
        }
        long epoch = GateSession.epoch();
        web.evaluateJavascript(
                "window.StudioBack ? window.StudioBack() : false",
                value -> {
                    if (!destroyed && GateSession.accepts(epoch) && "false".equals(value))
                        finishAfterTransition();
                });
    }

    private void consumeSharedLink() {
        // The sheet needs the build capabilities from boot, including on a cold share.
        if (!bootSent || !visible()) return;
        Intent intent = getIntent();
        if (!Intent.ACTION_SEND.equals(intent.getAction())) return;
        CharSequence value = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        intent.removeExtra(Intent.EXTRA_TEXT);
        intent.setAction(Intent.ACTION_MAIN);
        if (value != null)
            try {
                emit("videoLink", object("url", VideoUrl.parse(value.toString())));
            } catch (Exception e) {
                error(e);
            }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (Intent.ACTION_SEND.equals(intent.getAction())) consumeSharedLink();
        else emit("navigate", object("screen", intent.getStringExtra("screen")));
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (!secureInitialized() || !GateSession.isOpen()) return;
        UiHost.colors(this, root, web);
        web.getSettings().setTextZoom(Math.round(100 * c.fontScale));
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("selection", selection);
        if (pendingAudio != null) {
            state.putString("pendingAudioEngine", pendingAudio.engine);
            state.putString("pendingAudioLanguage", pendingAudio.language);
        }
        state.putString("exportId", exportId);
        state.putString("exportFormat", exportFormat);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!secureInitialized() || !GateSession.isOpen()) return;
        resumed = true;
        VoiceState.observe(recordingChanged);
        if (web != null) {
            web.onResume();
            UiHost.syncLanguage(web);
        }
        if (pendingBoot) sendBoot();
        emit("resume", new JSONObject());
        wakeMeters();
        consumeSharedLink();
    }

    @Override
    protected void onVaultLocked() {
        microphoneRequest = "";
        permissionRequest = "";
        if (web != null && ready) web.evaluateJavascript(UiMessage.Receiver.STUDIO.lock(), null);
        if (speech != null) speech.stop();
        cancelProfile();
        if (root != null) root.setKeepScreenOn(false);
        if (playback != null) playback.close();
        main.removeCallbacks(pulse);
    }

    @Override
    protected void onPause() {
        if (secureInitialized()) {
            resumed = false;
            VoiceState.stopObserving(recordingChanged);
            speech.stop();
            cancelProfile();
            root.setKeepScreenOn(false);
            emit("visibility", object("visible", false));
            main.removeCallbacks(pulse);
            playback.pause();
            if (web != null) web.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        VoiceState.stopObserving(recordingChanged);
        main.removeCallbacksAndMessages(null);
        if (speech != null) speech.close();
        if (enrollment != null) enrollment.close();
        if (playback != null) playback.close();
        // Exports own a different reader. Close Studio only after its work has drained.
        io.execute(
                () -> {
                    if (store != null) store.close();
                });
        io.shutdown();
        RagManager task = embeddingTask;
        if (task != null) task.cancel();
        embeddings.shutdown();
        files.shutdown();
        if (web != null) {
            web.removeJavascriptInterface("Studio");
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
