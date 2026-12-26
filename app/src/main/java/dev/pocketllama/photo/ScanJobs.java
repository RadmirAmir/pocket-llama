package dev.pocketllama.photo;

import android.content.Context;
import android.content.Intent;

import dev.pocketllama.I18n;
import dev.pocketllama.security.GateSession;
import dev.pocketllama.voice.VoiceState;
import dev.pocketllama.voice.VoiceStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;

/** Reserve the cross-process OCR slot only after validating the document and edit consent. */
final class ScanJobs {
    private final Context context;
    private final PhotoStore store;
    private final DocumentStore docs;

    ScanJobs(Context context, PhotoStore store, DocumentStore docs) {
        this.context = context.getApplicationContext();
        this.store = store;
        this.docs = docs;
    }

    static void requireMember(JSONObject doc, String page) throws Exception {
        JSONArray ids = doc.getJSONArray("pages");
        for (int i = 0; i < ids.length(); i++) if (ids.getString(i).equals(page)) return;
        throw new IOException(I18n.t("Страница не относится к документу"));
    }

    private void checkDetails(JSONObject doc, String target) throws Exception {
        requireMember(doc, target);
        JSONObject candidate = store.get(target), analysis = candidate.optJSONObject("analysis");
        if (!candidate.optString("engine").equals("surya")
                || analysis == null
                || analysis.optBoolean("pagePending")
                || analysis.optBoolean("layoutPending")
                || analysis.optJSONArray("blocks") == null)
            throw new IOException(I18n.t("Сначала завершите распознавание страницы в Surya"));
        JSONArray blocks = analysis.getJSONArray("blocks");
        for (int i = 0; i < blocks.length(); i++)
            if (!blocks.getJSONObject(i).optBoolean("complete"))
                throw new IOException(I18n.t("Сначала завершите распознавание областей"));
    }

    private void checkEdits(JSONArray pages) throws Exception {
        for (int i = 0; i < pages.length(); i++) {
            JSONObject page = store.metadata(pages.getString(i), false);
            if (page == null) throw new IOException(I18n.t("Фото не найдено"));
            if (page.optBoolean("edited"))
                throw new IOException(
                        I18n.t("Подтвердите замену ручных исправлений перед распознаванием"));
        }
    }

    JSONObject start(JSONObject doc, String action, JSONObject args, long epoch) throws Exception {
        String id = doc.getString("id");
        try (VoiceStore voices = new VoiceStore(context)) {
            if (voices.anyBusy() || VoiceState.busy)
                throw new IOException(I18n.t("Сначала завершите запись или обработку речи"));
        }
        JSONArray pages = doc.getJSONArray("pages");
        if (pages.length() == 0) throw new IOException(I18n.t("Добавьте страницы документа"));
        boolean restart = args.optBoolean("restart");
        boolean refine = "details".equals(action);
        boolean details =
                refine
                        || (!restart
                                && doc.optString("state").equals("interrupted")
                                && doc.optString("task").equals("details"));
        String target = refine ? args.optString("page") : doc.optString("taskPage");
        if (details) checkDetails(doc, target);
        else if (!args.optBoolean("replaceEdited")) checkEdits(pages);
        String engine = doc.optString("engine");
        if (!details && OcrModels.installing(engine))
            throw new IOException(I18n.t("Сначала завершите загрузку модели"));
        boolean download = !details && engine.equals(args.optString("downloadEngine"));
        if (!details
                && !download
                && (PhotoStore.OPEN.equals(engine) || PhotoStore.OVIS.equals(engine))
                && !new OcrModelPack(context.getFilesDir(), engine).ready())
            throw new IOException(I18n.t("Подтвердите загрузку модели OCR"));
        GateSession.requireOpen(epoch);
        store.reserveJob(details ? target : pages.getString(0));
        boolean claimed = false;
        try {
            docs.claim(id, details ? "details" : "ocr", target);
            claimed = true;
            if (!details && restart)
                for (int i = 0; i < pages.length(); i++) store.resetRecognition(pages.getString(i));
            GateSession.requireOpen(epoch);
            context.startForegroundService(
                    new Intent(context, OcrService.class)
                            .setAction(OcrService.START)
                            .putExtra("downloadEngine", download ? engine : "")
                            .putExtra("id", id));
        } catch (Exception e) {
            try {
                if (claimed)
                    docs.progress(
                            id,
                            "interrupted",
                            I18n.t("Не удалось начать OCR. Повторите распознавание."),
                            0);
            } finally {
                store.finishJob();
            }
            throw e;
        }
        return docs.detail(id);
    }
}
