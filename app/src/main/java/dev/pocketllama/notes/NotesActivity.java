package dev.pocketllama.notes;

import static dev.pocketllama.UiMessage.object;

import android.content.res.Configuration;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.FrameLayout;

import dev.pocketllama.I18n;
import dev.pocketllama.UiHost;
import dev.pocketllama.UiMessage;
import dev.pocketllama.security.GateSession;
import dev.pocketllama.security.SecureActivity;

import org.json.JSONObject;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Local-only editor. Every input is staged natively; pause/back drain accepted edits. */
public final class NotesActivity extends SecureActivity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ScheduledExecutorService io = Executors.newSingleThreadScheduledExecutor();
    private final Object draftLock = new Object();
    private WebView web;
    private FrameLayout root;
    private NoteStore store;
    private volatile boolean ready, destroyed, pendingBoot;
    private volatile String selection = "";
    private Editing editing;
    private boolean scheduled;

    private static final class Editing {
        final String id, token = UUID.randomUUID().toString();
        final NoteDraft draft;
        long revision;

        Editing(JSONObject note) throws Exception {
            id = note.getString("id");
            revision = note.getLong("revision");
            draft = new NoteDraft(note.getString("title"), note.getString("body"));
        }
    }

    @Override
    protected void onSecureCreate(Bundle state) {
        secureBack(this::navigateBack);
        selection =
                state == null ? getIntent().getStringExtra("note") : state.getString("note", "");
        if (selection == null) selection = "";
        root = new FrameLayout(this);
        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        UiHost.attach(this, root, web);
        web.addJavascriptInterface(new Bridge(), "Notes");
        web.loadUrl(UiHost.ORIGIN + "notes.html");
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
            return UiHost.appearance(NotesActivity.this);
        }

        @JavascriptInterface
        public void ready() {
            if (destroyed) return;
            ready = true;
            pendingBoot = true;
            main.post(NotesActivity.this::boot);
        }

        @JavascriptInterface
        public String stage(String token, long sequence, String title, String body) {
            long epoch = GateSession.epoch();
            try {
                synchronized (draftLock) {
                    if (destroyed || !GateSession.accepts(epoch))
                        return I18n.t("Введите код входа");
                    if (editing == null || !editing.token.equals(token))
                        throw new IOException("Редактор уже закрыт");
                    editing.draft.stage(sequence, title, body);
                    scheduleSave();
                }
                return "";
            } catch (Exception e) {
                return useful(e);
            }
        }

        @JavascriptInterface
        public boolean patch(String token, long sequence, int start, int end, String replacement) {
            long epoch = GateSession.epoch();
            synchronized (draftLock) {
                if (destroyed
                        || !GateSession.accepts(epoch)
                        || editing == null
                        || !editing.token.equals(token)
                        || !editing.draft.patch(sequence, start, end, replacement)) return false;
                scheduleSave();
                return true;
            }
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
            if (!GateSession.accepts(epoch)) return;
            submit(
                    () -> {
                        try {
                            GateSession.requireOpen(epoch);
                            if (store == null) throw new IOException("Хранилище ещё открывается");
                            JSONObject result = act(action, new JSONObject(payload), epoch);
                            emit("reply", object("request", request, "value", result), epoch);
                        } catch (Exception e) {
                            emit("reply", object("request", request, "error", useful(e)), epoch);
                        }
                    });
        }
    }

    private void submit(Runnable action) {
        if (destroyed) return;
        try {
            io.execute(
                    () -> {
                        if (!destroyed) action.run();
                    });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            /* closed */
        }
    }

    private void boot() {
        if (!ready || !pendingBoot || destroyed || !GateSession.isOpen()) return;
        pendingBoot = false;
        long epoch = GateSession.epoch();
        submit(
                () -> {
                    if (!GateSession.accepts(epoch)) {
                        pendingBoot = true;
                        main.post(this::boot);
                        return;
                    }
                    try {
                        if (store == null) store = new NoteStore(this);
                        store.getWritableDatabase();
                        emit("boot", object("selection", selection), epoch);
                    } catch (Exception e) {
                        emit("error", object("message", useful(e)), epoch);
                    }
                });
    }

    // Always called under draftLock. A snapshot is copied only at the save
    // boundary. A slow SQLCipher write never holds the bridge lock.
    private void scheduleSave() {
        if (scheduled || destroyed) return;
        scheduled = true;
        try {
            io.schedule(
                    () -> {
                        synchronized (draftLock) {
                            scheduled = false;
                        }
                        if (!destroyed) drain();
                    },
                    200,
                    TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            scheduled = false;
        }
    }

    private void drain() {
        try {
            flushDraft();
        } catch (Exception e) {
            String token;
            synchronized (draftLock) {
                token = editing == null ? "" : editing.token;
            }
            emit("saveError", object("token", token, "message", useful(e)), GateSession.epoch());
        }
    }

    private JSONObject act(String action, JSONObject args, long epoch) throws Exception {
        switch (action) {
            case "list":
                flushDraft();
                GateSession.requireOpen(epoch);
                return store.list(
                        args.optString("query"),
                        args.optBoolean("trash"),
                        args.optInt("offset"),
                        args.optInt("limit", 50));
            case "create":
                flushDraft();
                GateSession.requireOpen(epoch);
                return edit(store.create());
            case "open":
                {
                    flushDraft();
                    GateSession.requireOpen(epoch);
                    JSONObject note = store.get(args.getString("id"));
                    if (note.optLong("deleted") > 0) return note;
                    return edit(note);
                }
            case "flush":
                flushDraft();
                return object("ok", true);
            case "close":
                flushDraft();
                GateSession.requireOpen(epoch);
                synchronized (draftLock) {
                    editing = null;
                    selection = "";
                }
                return object("ok", true);
            case "pin":
                flushDraft();
                GateSession.requireOpen(epoch);
                return store.pin(args.getString("id"), args.getBoolean("pinned"));
            case "trash":
            case "restore":
                {
                    flushDraft();
                    GateSession.requireOpen(epoch);
                    String id = args.getString("id");
                    store.trash(id, action.equals("trash"));
                    synchronized (draftLock) {
                        if (editing != null && editing.id.equals(id)) {
                            editing = null;
                            selection = "";
                        }
                    }
                    return object("ok", true);
                }
            case "purge":
                store.purge(args.getString("id"));
                return object("ok", true);
            case "back":
                flushDraft();
                main.post(
                        () -> {
                            if (!destroyed && GateSession.accepts(epoch)) finish();
                        });
                return object("ok", true);
            default:
                throw new IOException("Неизвестное действие");
        }
    }

    private JSONObject edit(JSONObject note) throws Exception {
        synchronized (draftLock) {
            editing = new Editing(note);
            selection = editing.id;
            return note.put("token", editing.token);
        }
    }

    private void flushDraft() throws Exception {
        Editing e;
        synchronized (draftLock) {
            e = editing;
        }
        if (e == null) return;
        NoteDraft.Snapshot snapshot = e.draft.pending();
        if (snapshot == null) return;
        long updated = store.update(e.id, e.revision, snapshot.title, snapshot.body);
        e.revision++;
        e.draft.acknowledge(snapshot.sequence);
        emit(
                "saved",
                object("token", e.token, "sequence", snapshot.sequence, "updated", updated),
                GateSession.epoch());
    }

    private static String useful(Exception e) {
        return I18n.t(
                e instanceof IOException || e instanceof IllegalArgumentException
                        ? e.getMessage()
                        : "Не удалось сохранить заметку. Ваш текст остаётся в редакторе. Повторите"
                                + " сохранение");
    }

    private void emit(String type, JSONObject data, long epoch) {
        if (destroyed || !ready) return;
        String event = UiMessage.Receiver.NOTES.script(type, data);
        main.post(
                () -> {
                    if (destroyed) return;
                    if (GateSession.accepts(epoch)) web.evaluateJavascript(event, null);
                    else if ("boot".equals(type)) {
                        pendingBoot = true;
                        boot();
                    }
                });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!secureInitialized() || !GateSession.isOpen()) return;
        if (web != null) {
            web.onResume();
            UiHost.colors(this, root, web);
            UiHost.syncLanguage(web);
        }
        if (!ready) return;
        boot();
        long epoch = GateSession.epoch();
        submit(
                () -> {
                    drain();
                    Editing active;
                    synchronized (draftLock) {
                        active = editing;
                    }
                    emit(
                            "resume",
                            object(
                                    "selection",
                                    selection,
                                    "token",
                                    active == null ? "" : active.token,
                                    "sequence",
                                    active == null ? 0 : active.draft.savedSequence()),
                            epoch);
                });
    }

    @Override
    protected void onPause() {
        if (secureInitialized()) {
            // Edits were already staged natively. Drain on the same serial
            // executor before the delayed timer, even if WebView is suspended.
            submit(this::drain);
            if (web != null) web.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onVaultLocked() {
        if (web != null && ready) web.evaluateJavascript(UiMessage.Receiver.NOTES.lock(), null);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("note", selection);
    }

    @Override
    public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (web != null) {
            UiHost.colors(this, root, web);
            web.getSettings().setTextZoom(Math.round(100 * configuration.fontScale));
        }
    }

    private void navigateBack() {
        if (web == null) {
            finish();
            return;
        }
        web.evaluateJavascript("window.NoteBack&&window.NoteBack()", null);
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        io.execute(
                () -> {
                    try {
                        flushDraft();
                    } catch (Exception ignored) {
                    }
                    synchronized (draftLock) {
                        editing = null;
                    }
                    if (store != null) store.close();
                });
        io.shutdown();
        if (web != null) {
            web.removeJavascriptInterface("Notes");
            web.destroy();
        }
        super.onDestroy();
    }
}
