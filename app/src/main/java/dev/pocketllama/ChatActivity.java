package dev.pocketllama;

import static dev.pocketllama.UiMessage.Receiver.CHAT;
import static dev.pocketllama.UiMessage.object;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.text.Editable;
import android.text.InputType;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import dev.pocketllama.core.ServerConfig;
import dev.pocketllama.photo.PhotoStore;
import dev.pocketllama.rag.RagAssets;
import dev.pocketllama.rag.RagManager;
import dev.pocketllama.search.WebQuery;
import dev.pocketllama.search.WebSearch;
import dev.pocketllama.security.GateSession;
import dev.pocketllama.security.SecureActivity;
import dev.pocketllama.voice.VoiceActivity;
import dev.pocketllama.voice.VoiceState;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Only the local chat document can access this bridge. Every asynchronous result belongs to the
 * access epoch in which the user requested it.
 */
public final class ChatActivity extends SecureActivity {
    private static final String PAGE = UiHost.ORIGIN + "chat.html";
    private static final int PICK_FILES = 10;
    private final ExecutorService io = Executors.newFixedThreadPool(3);
    private final AtomicBoolean checking = new AtomicBoolean(),
            refreshPending = new AtomicBoolean();
    private final Runnable runtimeChange = this::refreshState;
    private final List<Runnable> waitingResults = new ArrayList<>();
    private final Object operation = new Object();
    private volatile ChatTurn turn;
    private volatile RagManager indexing;
    private volatile boolean destroyed, pageReady, chatBooted, vision;
    // Never persist web search consent, even when unlocking within the grace period.
    private volatile WebConsent webConsent;
    private boolean interruptedByLock;
    private int systemBack, pageReplies;
    private boolean backRegistered;
    private long loadingEpoch = -1;
    private WebView web;
    private FrameLayout root;
    private ConfigStore store;

    private static final class WebConsent {
        final long epoch;
        final WebSearch.ParallelKey parallelKey;

        WebConsent(long epoch, WebSearch.ParallelKey parallelKey) {
            this.epoch = epoch;
            this.parallelKey = parallelKey;
        }
    }

    @Override
    protected void onSecureCreate(Bundle state) {
        store = new ConfigStore(this);
        root = new FrameLayout(this);
        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        UiHost.attach(this, root, web);
        web.addJavascriptInterface(new Bridge(), "Pocket");
        web.loadUrl(PAGE);
        if (hasWindowFocus()) registerChatBack();
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && web != null) registerChatBack();
    }

    // Let the fresh WebView and window attach before registering. Equal-priority
    // callbacks are dispatched newest first. Never outrank a later IME or dialog.
    private void registerChatBack() {
        if (backRegistered || destroyed || isFinishing()) return;
        secureBack(this::leave);
        backRegistered = true;
    }

    private boolean accepts(long epoch) {
        return !destroyed && GateSession.accepts(epoch);
    }

    private boolean working() {
        return turn != null || indexing != null;
    }

    /** Screen tasks may be discarded on destruction. Accepted writes use ChatStore instead. */
    private boolean execute(Runnable task) {
        if (destroyed) return false;
        try {
            io.execute(task);
            return true;
        } catch (RejectedExecutionException closed) {
            if (!destroyed) throw closed;
            return false;
        }
    }

    private void ui(long epoch, Runnable task) {
        if (accepts(epoch))
            runOnUiThread(
                    () -> {
                        if (accepts(epoch) && !isFinishing()) task.run();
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
            return UiHost.appearance(ChatActivity.this);
        }

        @JavascriptInterface
        public void ready() {
            pageReady = true;
            long epoch = GateSession.epoch();
            ui(epoch, () -> boot(epoch));
        }

        @JavascriptInterface
        public void refresh() {
            refreshState();
        }

        @JavascriptInterface
        public void back() {
            ui(GateSession.epoch(), ChatActivity.this::finishChat);
        }

        @JavascriptInterface
        public void settings() {
            ui(
                    GateSession.epoch(),
                    () -> {
                        startActivity(
                                new Intent(ChatActivity.this, VoiceActivity.class)
                                        .putExtra("screen", "settings")
                                        .addFlags(
                                                Intent.FLAG_ACTIVITY_CLEAR_TOP
                                                        | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                        finish();
                    });
        }

        @JavascriptInterface
        public void startModel() {
            long epoch = GateSession.epoch();
            if (accepts(epoch)) execute(() -> launchModel(epoch));
        }

        @JavascriptInterface
        public void pick(boolean imageOnly) {
            ui(GateSession.epoch(), () -> pickFiles(imageOnly));
        }

        @JavascriptInterface
        public void save(String history) {
            long epoch = GateSession.epoch();
            if (!accepts(epoch) || !chatBooted) return;
            ChatStore.save(getApplicationContext(), history, e -> fail(epoch, e));
        }

        @JavascriptInterface
        public void report(String messageId) {
            long epoch = GateSession.epoch();
            if (!accepts(epoch) || !chatBooted || messageId == null || messageId.length() > 100)
                return;
            ChatStore.read(
                    () -> {
                        if (!accepts(epoch)) return;
                        try {
                            FeedbackReporter report =
                                    FeedbackReporter.prepare(getApplicationContext(), messageId);
                            ui(
                                    epoch,
                                    () ->
                                            showSecureDialog(
                                                    report.dialog(ChatActivity.this, io, epoch)));
                        } catch (Exception e) {
                            fail(epoch, e);
                        }
                    });
        }

        @JavascriptInterface
        public void copy(String text) {
            if (text == null || text.length() > 1024 * 1024) return;
            ui(
                    GateSession.epoch(),
                    () -> {
                        ClipData clip = ClipData.newPlainText(I18n.t("Ответ модели"), text);
                        PersistableBundle extras = new PersistableBundle();
                        extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                        clip.getDescription().setExtras(extras);
                        getSystemService(ClipboardManager.class).setPrimaryClip(clip);
                    });
        }

        @JavascriptInterface
        public void newChat() {
            long epoch = GateSession.epoch();
            ui(
                    epoch,
                    () -> {
                        if (!chatBooted || working()) return;
                        showSecureDialog(
                                new AlertDialog.Builder(ChatActivity.this)
                                        .setTitle(I18n.t("Начать новый диалог?"))
                                        .setMessage(
                                                I18n.t("Текущая история и вложения будут очищены."))
                                        .setNegativeButton(I18n.t("Отмена"), null)
                                        .setPositiveButton(
                                                I18n.t("Новый диалог"),
                                                (dialog, which) -> {
                                                    if (!accepts(epoch) || working()) return;
                                                    disconnectWeb();
                                                    emit(epoch, "reset", new JSONObject());
                                                })
                                        .create());
                    });
        }

        @JavascriptInterface
        public void stop() {
            stopAnswer();
        }

        @JavascriptInterface
        public void setWebSearch(boolean enable) {
            long epoch = GateSession.epoch();
            ui(epoch, () -> changeWebConsent(epoch, enable));
        }

        @JavascriptInterface
        public void openWebSource(String url) {
            long epoch = GateSession.epoch();
            if (url == null || !WebQuery.publicUrl(url)) return;
            ui(
                    epoch,
                    () -> {
                        if (working()) return;
                        try {
                            startActivity(
                                    new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                            .addCategory(Intent.CATEGORY_BROWSABLE));
                        } catch (Exception e) {
                            fail(epoch, new IOException(I18n.t("Не удалось открыть ссылку")));
                        }
                    });
        }

        @JavascriptInterface
        public void rag(String action) {
            long epoch = GateSession.epoch();
            if (accepts(epoch)) knowledgeAction(epoch, action);
        }

        @JavascriptInterface
        public void openRagSource(String value) {
            long epoch = GateSession.epoch();
            if (!accepts(epoch) || value == null || value.length() > 16384 || working()) return;
            execute(
                    () -> {
                        if (!accepts(epoch)) return;
                        try {
                            Intent intent = ChatSource.resolve(ChatActivity.this, value);
                            ui(epoch, () -> startActivity(intent));
                        } catch (Exception e) {
                            fail(epoch, e);
                        }
                    });
        }

        @JavascriptInterface
        public void send(String id, String json) {
            long epoch = GateSession.epoch();
            if (!accepts(epoch) || !chatBooted) return;
            if (id == null
                    || json == null
                    || id.length() > 100
                    || json.length() > ChatStore.MAX_BYTES) {
                emit(
                        epoch,
                        "failed",
                        object("id", id, "message", I18n.t("Слишком большой запрос")));
                return;
            }
            beginTurn(epoch, id, json);
        }
    }

    private void launchModel(long epoch) {
        if (!accepts(epoch)) return;
        try {
            if (RagManager.busy()) throw new IOException(I18n.t("База знаний уже обновляется"));
            if (VoiceState.busy || PhotoStore.busy(this))
                throw new IOException(I18n.t("Сначала завершите запись или обработку"));
            store.load().validate();
            ui(
                    epoch,
                    () -> {
                        try {
                            startForegroundService(
                                    new Intent(this, InferenceService.class)
                                            .setAction(InferenceService.START));
                            refreshState();
                        } catch (Exception e) {
                            fail(epoch, e);
                        }
                    });
        } catch (Exception e) {
            fail(epoch, e);
        }
    }

    private void changeWebConsent(long epoch, boolean enable) {
        if (!enable) {
            disconnectWeb();
            return;
        }
        if (working() || webConsent != null) return;
        AlertDialog.Builder builder =
                new AlertDialog.Builder(this)
                        .setTitle(I18n.t("Включить интернет-поиск?"))
                        .setNegativeButton(
                                I18n.t("Отмена"),
                                (d, w) -> emit(epoch, "webState", object("enabled", false)))
                        .setOnCancelListener(d -> emit(epoch, "webState", object("enabled", false)));
        // isPlay() defaults to true on missing metadata. Require an explicit channel
        // before offering credentials or disclosing which providers receive queries.
        final String channel;
        try {
            channel = DistributionConfig.get(this).getString("channel");
        } catch (Exception missing) {
            emit(epoch, "webState", object("enabled", false));
            fail(epoch, missing);
            return;
        }
        if ("play".equals(channel)) {
            showPlayWebConsent(epoch, builder);
            return;
        }
        showSecureDialog(
                builder.setMessage(
                                I18n.t(
                                        "Поиск выполняется в фоне. Bing и Википедия получают"
                                            + " обычные запросы, Google Новости и Bing News —"
                                            + " запросы о новостях. Эти сервисы видят ваш IP-адрес."
                                            + " Модель может включить в запросы личные сведения из"
                                            + " переписки, вложений и базы знаний. Включайте поиск"
                                            + " только для данных, которыми готовы поделиться."))
                        .setPositiveButton(
                                I18n.t("Включить поиск"), (d, w) -> enableWeb(epoch, null))
                        .create());
    }

    private void showPlayWebConsent(long epoch, AlertDialog.Builder builder) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFocusableInTouchMode(true);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad / 2, pad, pad / 2);
        scroll.addView(layout);
        TextView disclosure = new TextView(this);
        disclosure.setText(I18n.t("Обычные и новостные запросы сначала получает Exa. При сбое, исчерпании лимита или пустом ответе приложение автоматически отправляет тот же запрос в Parallel. Если и там нет результатов, обычные запросы получают Wiby и Википедия, а новостные — GDELT и при необходимости Hacker News через Algolia. Для ленты Википедии передаются только дата и язык.\n\nСервисы видят ваш IP-адрес. Exa и Parallel могут обучать модели на запросах. Модель может включить в запрос сведения из чата, вложений и базы знаний. Не включайте поиск при работе с личными данными."));
        disclosure.append("\n\n" + I18n.t("Без ключа доступен пробный поиск в Parallel с лимитом запросов. Если указать свой ключ, Parallel может взимать плату только за запросы, которые получит после Exa. Для коммерческой интеграции нужен соответствующий платный договор с Parallel.\n\nКлюч хранится в памяти до отключения поиска, блокировки или закрытия чата."));
        layout.addView(disclosure);

        EditText input =
                new EditText(this) {
                    @Override
                    protected void onDetachedFromWindow() {
                        // SecureActivity also dismisses the dialog when locking or replacing it.
                        getText().clear();
                        super.onDetachedFromWindow();
                    }
                };
        input.setHint(I18n.t("Ключ API Parallel (необязательно)"));
        input.setSingleLine(true);
        input.setInputType(
                InputType.TYPE_CLASS_TEXT
                        | InputType.TYPE_TEXT_VARIATION_PASSWORD
                        | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setImeOptions(
                EditorInfo.IME_ACTION_DONE
                        | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                        | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setSaveEnabled(false);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        if (android.os.Build.VERSION.SDK_INT >= 30)
            input.setImportantForContentCapture(
                    View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
        layout.addView(input);
        scroll.requestFocus();
        AlertDialog dialog =
                builder.setView(scroll).setPositiveButton(I18n.t("Включить поиск"), null).create();
        dialog.setOnShowListener(
                ignored ->
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                                .setOnClickListener(
                                        view -> {
                                            if (!dialog.isShowing() || !accepts(epoch)) return;
                                            Editable text = input.getText();
                                            WebSearch.ParallelKey key;
                                            try {
                                                key = text.length() == 0
                                                        ? null
                                                        : new WebSearch.ParallelKey(text);
                                            } catch (IllegalArgumentException invalid) {
                                                input.requestFocus();
                                                input.setError(I18n.t("Введите от 1 до 512 печатных символов ASCII без пробелов."));
                                                return;
                                            }
                                            text.clear();
                                            enableWeb(epoch, key);
                                            dialog.dismiss();
                                        }));
        showSecureDialog(dialog);
    }

    private void enableWeb(long epoch, WebSearch.ParallelKey key) {
        if (!accepts(epoch) || webConsent != null) {
            if (key != null) key.close();
            return;
        }
        webConsent = new WebConsent(epoch, key);
        emit(epoch, "webState", object("enabled", true));
    }

    private void revokeWebConsent() {
        WebConsent previous = webConsent;
        webConsent = null;
        if (previous != null && previous.parallelKey != null) previous.parallelKey.close();
    }

    private void disconnectWeb() {
        boolean enabled = webConsent != null;
        revokeWebConsent();
        if (enabled) stopAnswer();
        emit(GateSession.epoch(), "webState", object("enabled", false));
    }

    private void beginTurn(long epoch, String id, String json) {
        ChatTurn next;
        synchronized (operation) {
            if (!accepts(epoch)) return;
            if (working()) {
                emit(
                        epoch,
                        "failed",
                        object("id", id, "message", I18n.t("Предыдущий ответ ещё завершается")));
                return;
            }
            WebConsent consent = webConsent;
            next =
                    new ChatTurn(
                            this,
                            store,
                            id,
                            () -> accepts(epoch),
                            () -> consent != null && consent.epoch == epoch && webConsent == consent,
                            (type, data) -> emit(epoch, type, data),
                            consent == null ? null : consent.parallelKey);
            turn = next;
        }
        execute(
                () -> {
                    InferenceService.beginTurn();
                    try {
                        next.run(json);
                    } finally {
                        InferenceService.endTurn();
                        turn = null;
                        next.finish();
                        if (accepts(epoch) && next.failed()) refreshState();
                    }
                });
    }

    private void stopAnswer() {
        ChatTurn active = turn;
        if (active != null) active.cancel();
    }

    private void knowledgeAction(long epoch, String action) {
        if ("status".equals(action)) {
            execute(() -> queryIndex(epoch));
            return;
        }
        if ("cancel".equals(action)) {
            cancelIndex();
            return;
        }
        if (working()) return;
        if ("download".equals(action)) {
            execute(
                    () -> {
                        try {
                            String terms = RagAssets.terms(this);
                            ui(epoch, () -> showTerms(epoch, terms));
                        } catch (Exception e) {
                            fail(epoch, e);
                        }
                    });
        } else if ("build".equals(action)) index(epoch, "build");
        else if ("clear".equals(action))
            ui(
                    epoch,
                    () ->
                            showSecureDialog(
                                    new AlertDialog.Builder(this)
                                            .setTitle(I18n.t("Удалить поисковый индекс?"))
                                            .setMessage(
                                                    I18n.t(
                                                            "Исходные заметки, записи и документы"
                                                                + " сохранятся. При следующем"
                                                                + " поиске индекс можно построить"
                                                                + " заново."))
                                            .setNegativeButton(I18n.t("Отмена"), null)
                                            .setPositiveButton(
                                                    I18n.t("Удалить индекс"),
                                                    (d, w) -> index(epoch, "clear"))
                                            .create()));
    }

    private void showTerms(long epoch, String terms) {
        TextView text = new TextView(this);
        text.setText(terms);
        text.setTextSize(14);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        text.setPadding(pad, pad, pad, pad);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(text);
        showSecureDialog(
                new AlertDialog.Builder(this)
                        .setTitle(I18n.t("EmbeddingGemma · условия модели"))
                        .setView(scroll)
                        .setNegativeButton(I18n.t("Отмена"), null)
                        .setPositiveButton(
                                I18n.t("Принять и скачать"), (d, w) -> index(epoch, "download"))
                        .create());
    }

    private void index(long epoch, String action) {
        RagManager task;
        synchronized (operation) {
            if (!accepts(epoch) || working()) return;
            task =
                    new RagManager(
                            this,
                            () -> {
                                if (!accepts(epoch)) throw new InterruptedException();
                            },
                            data -> emit(epoch, "ragState", data));
            indexing = task;
        }
        emit(
                epoch,
                "ragState",
                object(
                        "working",
                        true,
                        "stage",
                        action,
                        "detail",
                        I18n.t("Подготавливаю базу знаний…")));
        execute(
                () -> {
                    try {
                        if (!accepts(epoch)) return;
                        if ("download".equals(action)) {
                            RagAssets.accept(this);
                            task.download();
                        } else if ("build".equals(action)) task.build();
                        else if ("clear".equals(action)) task.clear();
                    } catch (Exception e) {
                        emit(
                                epoch,
                                "ragState",
                                object("working", false, "error", ChatTurn.useful(e)));
                    } finally {
                        indexing = null;
                        // A cancelled worker can finish after unlock. Read fresh state in the new
                        // session.
                        queryIndex(GateSession.epoch());
                        refreshState();
                    }
                });
    }

    private void cancelIndex() {
        RagManager active = indexing;
        if (active != null) active.cancel();
    }

    private void queryIndex(long epoch) {
        if (!accepts(epoch)) return;
        try {
            emit(epoch, "ragState", RagManager.status(this));
        } catch (Exception e) {
            fail(epoch, e);
        }
    }

    /**
     * Merge overlapping service transitions, without losing a ready/stop event that arrives while
     * the capabilities request is in flight.
     */
    private void refreshState() {
        if (!pageReady || destroyed || !GateSession.isOpen()) return;
        refreshPending.set(true);
        if (!checking.compareAndSet(false, true)) return;
        execute(
                () -> {
                    try {
                        while (refreshPending.getAndSet(false)) {
                            long epoch = GateSession.epoch();
                            if (!accepts(epoch)) return;
                            try {
                                readState(epoch);
                            } catch (Exception e) {
                                fail(epoch, e);
                            }
                        }
                    } finally {
                        checking.set(false);
                        if (refreshPending.get()) refreshState();
                    }
                });
    }

    private void readState(long epoch) throws Exception {
        ServerConfig config = store.load();
        JSONObject state =
                object(
                        "ready",
                        false,
                        "active",
                        RuntimeState.active,
                        "vision",
                        false,
                        "status",
                        RuntimeState.status,
                        "model",
                        config.modelName,
                        "projector",
                        config.projectorName,
                        "context",
                        config.contextPerSlot,
                        "backend",
                        RuntimeState.active && !RuntimeState.effectiveBackend.isEmpty()
                                ? RuntimeState.effectiveBackend
                                : config.backend,
                        "cpu_profile",
                        RuntimeState.cpuProfile);
        if (RuntimeState.ready) {
            try {
                JSONObject caps = new ChatApi(config.port, store.apiKey()).capabilities();
                state.put("ready", true)
                        .put("vision", caps.optBoolean("vision", false))
                        .put("context", caps.optInt("context", config.contextPerSlot));
            } catch (Exception ignored) {
                state.put("status", I18n.t("Соединение с API недоступно")).put("retry", true);
            }
        }
        if (!accepts(epoch) || refreshPending.get()) return;
        vision = state.optBoolean("vision", false);
        emit(epoch, "state", state);
    }

    private void pickFiles(boolean imageOnly) {
        if (!chatBooted || working()) return;
        if (imageOnly && !vision) {
            emit(
                    GateSession.epoch(),
                    "error",
                    object(
                            "message",
                            I18n.t(
                                    "Изображения пока недоступны. В настройках выберите"
                                            + " vision-модель и совместимый mmproj, затем запустите"
                                            + " API.")));
            return;
        }
        Intent intent =
                new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(imageOnly ? "image/*" : "*/*")
                        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(intent, PICK_FILES);
        } catch (Exception e) {
            fail(GateSession.epoch(), e);
        }
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != PICK_FILES || result != RESULT_OK || data == null) return;
        if (!deferResult(() -> receivedFiles(data))) receivedFiles(data);
    }

    private void receivedFiles(Intent data) {
        if (!chatBooted) {
            waitingResults.add(() -> receivedFiles(data));
            return;
        }
        long epoch = GateSession.epoch();
        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            if (clip.getItemCount() > 4) {
                emit(
                        epoch,
                        "error",
                        object("message", I18n.t("Можно выбрать до четырёх вложений за раз")));
                return;
            }
            for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
        } else if (data.getData() != null) uris.add(data.getData());
        emit(epoch, "attachmentBusy", object("busy", true));
        execute(
                () -> {
                    try {
                        for (Uri uri : uris) {
                            if (!accepts(epoch)) break;
                            try {
                                emit(
                                        epoch,
                                        "attachment",
                                        ChatAttachment.read(getContentResolver(), uri, vision));
                            } catch (Exception e) {
                                fail(epoch, e);
                            }
                        }
                    } finally {
                        emit(epoch, "attachmentBusy", object("busy", false));
                    }
                });
    }

    private void boot(long epoch) {
        if (!accepts(epoch) || loadingEpoch == epoch) return;
        loadingEpoch = epoch;
        chatBooted = false;
        revokeWebConsent();
        ChatStore.read(
                () -> {
                    if (!accepts(epoch)) return;
                    try {
                        String script =
                                CHAT.script("boot", ChatStore.history(getApplicationContext())
                                        .put("isPlay", DistributionConfig.isPlay(this)));
                        ui(
                                epoch,
                                () -> {
                                    web.evaluateJavascript(script, null);
                                    chatBooted = true;
                                    loadingEpoch = -1;
                                    List<Runnable> pending = new ArrayList<>(waitingResults);
                                    waitingResults.clear();
                                    for (Runnable result : pending) result.run();
                                    refreshState();
                                    execute(() -> queryIndex(epoch));
                                });
                    } catch (Exception e) {
                        ui(
                                epoch,
                                () -> {
                                    loadingEpoch = -1;
                                    fail(epoch, e);
                                });
                    }
                });
    }

    private void emit(long epoch, String type, JSONObject data) {
        if (!pageReady || !accepts(epoch)) return;
        String script = CHAT.script(type, data);
        ui(epoch, () -> web.evaluateJavascript(script, null));
    }

    private void fail(long epoch, Exception e) {
        emit(epoch, "error", object("message", ChatTurn.useful(e)));
    }

    /** End the edit session here, before the window loses its IME connection. */
    private void finishChat() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController controller = web.getWindowInsetsController();
            if (controller != null) controller.hide(android.view.WindowInsets.Type.ime());
        } else {
            android.view.inputmethod.InputMethodManager imm =
                    getSystemService(android.view.inputmethod.InputMethodManager.class);
            if (imm != null) imm.hideSoftInputFromWindow(web.getWindowToken(), 0);
        }
        web.clearFocus();
        finish();
    }

    private void leave() {
        systemBack++;
        if (!chatBooted) {
            finishChat();
            return;
        }
        long epoch = GateSession.epoch();
        web.evaluateJavascript(
                CHAT.script("back", new JSONObject()),
                consumed -> {
                    pageReplies++;
                    if (!"true".equals(consumed)) ui(epoch, this::finishChat);
                });
    }

    @Override
    public void dump(
            String prefix, java.io.FileDescriptor fd, java.io.PrintWriter writer, String[] args) {
        super.dump(prefix, fd, writer, args);
        // Only navigation counters and window flags. Never include the draft or input events.
        android.view.WindowInsets insets = web == null ? null : web.getRootWindowInsets();
        boolean ime =
                android.os.Build.VERSION.SDK_INT >= 30
                        && insets != null
                        && insets.isVisible(android.view.WindowInsets.Type.ime());
        writer.println(
                prefix
                        + "PocketBack calls="
                        + systemBack
                        + " replies="
                        + pageReplies
                        + " ready="
                        + chatBooted
                        + " focus="
                        + hasWindowFocus()
                        + " ime="
                        + ime
                        + " finishing="
                        + isFinishing());
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        if (!secureInitialized()) return;
        UiHost.colors(this, root, web);
        web.getSettings().setTextZoom(Math.round(100 * c.fontScale));
    }

    @Override
    protected void onResume() {
        super.onResume();
        long epoch = GateSession.epoch();
        if (!secureInitialized() || !accepts(epoch)) return;
        web.onResume();
        RuntimeState.observe(runtimeChange);
        if (interruptedByLock) {
            interruptedByLock = false;
            if (chatBooted) {
                emit(epoch, "sessionRestored", object("indexing", indexing != null));
                execute(() -> queryIndex(epoch));
            }
        }
        UiHost.syncLanguage(web);
        if (pageReady && !chatBooted) boot(epoch);
        else if (chatBooted) refreshState();
    }

    @Override
    protected void onPause() {
        RuntimeState.stopObserving(runtimeChange);
        if (web != null) {
            if (chatBooted && GateSession.isOpen())
                web.evaluateJavascript(CHAT.script("flush", new JSONObject()), null);
            web.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onVaultLocked() {
        interruptedByLock = true;
        revokeWebConsent();
        stopAnswer();
        cancelIndex();
        if (web != null && pageReady) web.evaluateJavascript(CHAT.lock(), null);
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        RuntimeState.stopObserving(runtimeChange);
        revokeWebConsent();
        stopAnswer();
        cancelIndex();
        waitingResults.clear();
        io.shutdownNow();
        if (web != null) {
            root.removeView(web);
            web.removeJavascriptInterface("Pocket");
            web.destroy();
        }
        super.onDestroy();
    }
}
