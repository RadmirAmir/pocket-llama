package dev.pocketllama.voice;

import static dev.pocketllama.UiMessage.object;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import dev.pocketllama.ConfigStore;
import dev.pocketllama.I18n;
import dev.pocketllama.InferenceService;
import dev.pocketllama.models.ModelDownloadService;
import dev.pocketllama.models.TinyAsrModels;
import dev.pocketllama.photo.PhotoStore;
import dev.pocketllama.rag.RagManager;
import dev.pocketllama.video.PersonalVideo;
import dev.pocketllama.video.PlayVideoPolicy;
import dev.pocketllama.video.VideoImportService;
import dev.pocketllama.video.VideoUrl;

import org.json.JSONObject;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.function.BooleanSupplier;

/** Serial pre-flight checks and durable handoff to Android foreground services. */
final class StudioJobs {
    private final Context context;
    private final VoiceStore store;
    private final ConfigStore config;
    private final BooleanSupplier importing;

    StudioJobs(Context context, VoiceStore store, ConfigStore config, BooleanSupplier importing) {
        this.context = context.getApplicationContext();
        this.store = store;
        this.config = config;
        this.importing = importing;
    }

    void requireIdle() throws IOException {
        if (VoiceState.busy
                || importing.getAsBoolean()
                || RagManager.busy()
                || store.anyBusy()
                || PhotoStore.busy(context))
            throw new IOException(I18n.t("Сначала завершите текущую задачу"));
    }

    JSONObject record() throws Exception {
        requireIdle();
        String title =
                I18n.t("Запись ")
                        + new SimpleDateFormat(
                                        "d MMMM, HH:mm", Locale.forLanguageTag(I18n.language()))
                                .format(new Date());
        String id = store.create(title, true, 0, I18n.language());
        launch(
                id,
                new Intent(context, RecorderService.class).setAction(RecorderService.RECORD),
                "Не удалось открыть микрофон");
        return object("id", id);
    }

    static final class Asr {
        final String engine, language;

        Asr(String engine, String language) {
            this.engine = engine;
            this.language = language;
        }
    }

    Asr recognition(JSONObject args) throws Exception {
        String engine = args.optString("asr_engine", VoiceStore.CURRENT_ASR);
        String language = args.optString("asr_language", "");
        if (VoiceStore.CURRENT_ASR.equals(engine)) return new Asr(engine, I18n.language());
        if (!VoiceStore.TINY_ASR.equals(engine) || !TinyAsrModels.supported(language))
            throw new IOException(I18n.t("Выберите язык TinyASR"));
        Asr choice = new Asr(engine, language);
        requireInstalled(choice);
        return choice;
    }

    private void requireInstalled(Asr choice) throws Exception {
        if (!VoiceStore.TINY_ASR.equals(choice.engine)) return;
        if (!TinyAsrModels.installed(context, choice.language))
            throw new IOException(I18n.t("Загрузите языковой пакет TinyASR в настройках"));
    }

    void process(String id, JSONObject args) throws Exception {
        requireIdle();
        boolean restart = args.optBoolean("restart");
        // Check availability before a restart can delete earlier turns, notes or edits.
        JSONObject selection = args;
        if (!restart && !args.has("asr_engine")) {
            JSONObject previous = store.recognitionJob(id);
            if (VoiceStore.TINY_ASR.equals(previous.getString("asr_engine"))) selection = previous;
        }
        Asr choice = recognition(selection);
        if (restart && VoiceStore.TINY_ASR.equals(choice.engine)) {
            TinyAsrModels.prepare(context, choice.language, () -> {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            });
            TinyAsrModels.vad(context);
        }
        VoiceStore.RecordingSource source =
                store.prepareRecognition(
                        id,
                        args.optBoolean("diarize", true),
                        args.optInt("expected"),
                        args.has("diarization_engine")
                                ? args.getString("diarization_engine")
                                : null,
                        restart,
                        choice.language,
                        choice.engine);
        if (!source.video.isEmpty() && source.uri.isEmpty() && !VoiceStore.audio(context, id).isFile()) {
            startVideo(id);
            return;
        }
        startTranscription(id, source.samples == 0 ? source.uri : "");
    }

    private void startTranscription(String id, String uri) throws Exception {
        Intent work = new Intent(context, SpeechService.class).setAction(SpeechService.PROCESS);
        if (!uri.isEmpty()) work.putExtra("uri", uri);
        launch(
                id,
                work,
                "Задача прервана. Запись и контрольные точки сохранены; можно продолжить.");
    }

    void summarize(String id, boolean restart, boolean highlights) throws Exception {
        requireIdle();
        if (!highlights && config.load().modelName.isEmpty())
            throw new IOException(I18n.t("Добавьте модель для конспектов в Настройках"));
        if (!store.transcribed(id))
            throw new IOException(I18n.t("Сначала завершите распознавание"));
        launch(
                id,
                new Intent(context, SummaryService.class)
                        .setAction(SummaryService.START)
                        .putExtra(SummaryService.HIGHLIGHTS, highlights)
                        .putExtra("restart", restart),
                "Задача прервана. Запись и контрольные точки сохранены; можно продолжить.");
    }

    JSONObject video(JSONObject a) throws Exception {
        return video(a, null);
    }

    JSONObject video(JSONObject a, Uri local) throws Exception {
        requireIdle();
        String raw = a.optString("url");
        String url = VideoUrl.parse(raw);
        String reference = "";
        boolean play = dev.pocketllama.DistributionConfig.isPlay(context);
        if (play && !Boolean.TRUE.equals(a.opt("authorized")))
            throw new IOException(I18n.t("Подтвердите право на импорт"));
        if (a.has("youtubeReference")) {
            // The reference is for opening timestamps and export only. It never selects a downloader.
            if (!play || local != null || a.has("saveMp4")
                    || !(a.opt("youtubeReference") instanceof String)
                    || !VideoUrl.isPublisherMedia(raw) || !PlayVideoPolicy.canDownload(url))
                throw new IOException(I18n.t("Нужна разрешённая прямая ссылка на медиа. Можно выбрать свой файл."));
            reference = VideoUrl.youtube(VideoUrl.parse(a.getString("youtubeReference")));
            if (reference == null) throw new IOException(I18n.t("Вставьте ссылку на один ролик"));
        } else if (local != null) {
            if (!"content".equals(local.getScheme()) || local.getAuthority() == null || local.getAuthority().isEmpty())
                throw new IOException(I18n.t("Не удалось открыть файл"));
            String youtube = VideoUrl.youtube(url);
            if (youtube != null) url = youtube;
        } else if (play) {
            url = PersonalVideo.downloadUrl(context, url);
            if (url == null)
                throw new IOException(I18n.t("Нужна разрешённая прямая ссылка на медиа. Можно выбрать свой файл."));
        }
        boolean automatic = a.optBoolean("summarize", true);
        boolean highlights = a.optBoolean(SummaryService.HIGHLIGHTS);
        if (automatic && !highlights && config.load().modelName.isEmpty())
            throw new IOException(
                    I18n.t("Добавьте GGUF в Настройках или выберите только расшифровку"));
        String platform = VideoUrl.host(reference.isEmpty() ? url : reference);
        Asr choice = recognition(a);
        String video =
                store.create(
                        I18n.t("Видео по ссылке"),
                        a.optBoolean("diarize", true),
                        0,
                        choice.language,
                        choice.engine);
        ContentValues values = new ContentValues();
        values.put("video_url", url);
        values.put("video_reference", reference);
        values.put("video_platform", platform);
        boolean saveVideo = local == null && play && Boolean.TRUE.equals(a.opt("saveMp4"))
                && VideoUrl.youtube(url) != null && PersonalVideo.available(context);
        values.put("video_stage", local != null ? "ready" : saveVideo ? "queued_mp4" : "queued");
        if (local == null) {
            if (play) values.put("video_authorized", 1);
        } else {
            retainReadPermission(local);
            values.put("source_uri", local.toString());
        }
        values.put(
                "auto_summary",
                !automatic
                        ? 0
                        : highlights ? SummaryService.AUTO_HIGHLIGHTS : SummaryService.AUTO_MODEL);
        store.update(video, values);
        if (local == null) startVideo(video);
        else startTranscription(video, local.toString());
        return object("id", video);
    }

    private void startVideo(String id) throws Exception {
        launch(
                id,
                new Intent(context, VideoImportService.class).setAction(VideoImportService.START),
                "Не удалось запустить загрузку. Можно повторить.");
    }

    private void launch(String id, Intent work, String failure) throws Exception {
        try {
            context.startForegroundService(work.putExtra("id", id));
        } catch (RuntimeException e) {
            store.launchFailed(id, I18n.t(failure));
            throw e;
        }
    }

    void startServer() throws Exception {
        requireIdle();
        config.load().validate();
        context.startForegroundService(
                new Intent(context, InferenceService.class).setAction(InferenceService.START));
    }

    void download(String id) {
        context.startForegroundService(
                new Intent(context, ModelDownloadService.class)
                        .setAction(ModelDownloadService.START)
                        .putExtra("id", id));
    }

    void cancel(String id) throws Exception {
        String state = store.currentState(id);
        if ("downloading".equals(state))
            command(VideoImportService.class, VideoImportService.CANCEL, id);
        else if ("summarizing".equals(state))
            command(SummaryService.class, SummaryService.CANCEL, id);
        else if ("processing".equals(state) || "preparing".equals(state))
            command(SpeechService.class, SpeechService.CANCEL, id);
    }

    private void command(Class<?> service, String action, String id) {
        context.startService(new Intent(context, service).setAction(action).putExtra("id", id));
    }

    String audioTitle(Uri uri) {
        try (Cursor c =
                context.getContentResolver()
                        .query(
                                uri,
                                new String[] {OpenableColumns.DISPLAY_NAME},
                                null,
                                null,
                                null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) {
                String title = c.getString(0).replaceFirst("\\.[^.]+$", "").trim();
                if (!title.isEmpty()) return title.substring(0, Math.min(120, title.length()));
            }
        } catch (RuntimeException ignored) {
            /* Providers can omit display metadata. */
        }
        return I18n.t("Импортированная запись");
    }

    private void retainReadPermission(Uri uri) {
        try {
            context.getContentResolver()
                    .takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
        }
    }

    String importAudio(Uri uri, String title, Asr choice) throws Exception {
        requireIdle();
        requireInstalled(choice);
        retainReadPermission(uri);
        String id = store.create(title, true, 0, choice.language, choice.engine);
        ContentValues source = new ContentValues();
        source.put("source_uri", uri.toString());
        store.update(id, source);
        startTranscription(id, uri.toString());
        return id;
    }
}
