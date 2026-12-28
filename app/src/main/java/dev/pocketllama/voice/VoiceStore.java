package dev.pocketllama.voice;

import android.content.*;
import android.database.Cursor;

import net.zetetic.database.sqlcipher.*;

import org.json.*;

import java.io.*;
import java.nio.*;
import java.util.*;

/** SQLite WAL is both the cross-process control plane and the durable checkpoint log. */
public final class VoiceStore extends SQLiteOpenHelper {
    public static final String CURRENT_ASR = "gigaam-v4-ctc";
    static final String TINY_ASR = "tinyasr";
    private static final String LIVE_ASR = "gigaam-v4-rnnt-stream", FASTDIAR = "fastdiar-medium";
    // A publisher's signed media URL is private to the download job. Existing rows have no
    // separate reference, so their original link is still used for navigation and export.
    private static final String VIDEO_LINK = "COALESCE(NULLIF(video_reference,''),video_url)";

    public VoiceStore(Context c) {
        super(
                c.getApplicationContext(),
                dev.pocketllama.security.Vault.database(c).getAbsolutePath(),
                dev.pocketllama.security.Vault.databasePassword(c),
                null,
                4,
                0,
                dev.pocketllama.security.Vault.KEEP_DATABASE,
                dev.pocketllama.security.DatabaseSettings.HOOK,
                true);
        setWriteAheadLoggingEnabled(true);
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase d) {
        d.execSQL(
                "CREATE TABLE meetings(id TEXT PRIMARY KEY,title TEXT NOT NULL,created"
                    + " INTEGER,samples INTEGER DEFAULT 0,state TEXT DEFAULT 'ready',detail TEXT"
                    + " DEFAULT '',progress REAL DEFAULT 0,heartbeat INTEGER DEFAULT 0,summary TEXT"
                    + " DEFAULT '',summary_key TEXT DEFAULT '',source_uri TEXT DEFAULT '',diarize"
                    + " INTEGER DEFAULT 1,expected INTEGER DEFAULT 0,vad_done INTEGER DEFAULT"
                    + " 0,speakers_done INTEGER DEFAULT 0,asr_done INTEGER DEFAULT 0)");
        d.execSQL(
                "CREATE TABLE regions(mid TEXT REFERENCES meetings(id) ON DELETE CASCADE,idx"
                        + " INTEGER,start INTEGER,end INTEGER,PRIMARY KEY(mid,idx))");
        d.execSQL(
                "CREATE TABLE embeddings(mid TEXT REFERENCES meetings(id) ON DELETE CASCADE,idx"
                        + " INTEGER,start INTEGER,end INTEGER,vector BLOB,speaker INTEGER DEFAULT"
                        + " 0,score REAL DEFAULT 0,PRIMARY KEY(mid,idx))");
        d.execSQL("CREATE INDEX embedding_time ON embeddings(mid,start,end)");
        d.execSQL(
                "CREATE TABLE parts(mid TEXT REFERENCES meetings(id) ON DELETE CASCADE,idx"
                        + " INTEGER,PRIMARY KEY(mid,idx))");
        d.execSQL(
                "CREATE TABLE words(mid TEXT REFERENCES meetings(id) ON DELETE CASCADE,part"
                        + " INTEGER,idx INTEGER,start INTEGER,end INTEGER,speaker INTEGER,text"
                        + " TEXT,PRIMARY KEY(mid,part,idx))");
        d.execSQL("CREATE INDEX word_time ON words(mid,start)");
        d.execSQL(
                "CREATE TABLE turns(mid TEXT REFERENCES meetings(id) ON DELETE CASCADE,idx"
                        + " INTEGER,start INTEGER,end INTEGER,speaker INTEGER,text TEXT,PRIMARY"
                        + " KEY(mid,idx))");
        d.execSQL(
                "CREATE TABLE names(mid TEXT REFERENCES meetings(id) ON DELETE CASCADE,speaker"
                        + " INTEGER,name TEXT,PRIMARY KEY(mid,speaker))");
        d.execSQL(
                "CREATE TABLE edits(mid TEXT REFERENCES meetings(id) ON DELETE CASCADE,idx"
                        + " INTEGER,speaker INTEGER,text TEXT,PRIMARY KEY(mid,idx))");
        d.execSQL(
                "CREATE TABLE notes(mid TEXT REFERENCES meetings(id) ON DELETE CASCADE,pass"
                        + " INTEGER,idx INTEGER,text TEXT,PRIMARY KEY(mid,pass,idx))");
        folded(d);
        videos(d);
        languages(d);
    }

    private void folded(SQLiteDatabase d) {
        d.execSQL("ALTER TABLE meetings ADD COLUMN title_fold TEXT DEFAULT ''");
        d.execSQL("ALTER TABLE turns ADD COLUMN text_fold TEXT DEFAULT ''");
        d.execSQL("ALTER TABLE edits ADD COLUMN text_fold TEXT DEFAULT ''");
        for (String table : new String[] {"meetings", "turns", "edits"}) {
            String column = table.equals("meetings") ? "title" : "text";
            try (Cursor cursor =
                    d.rawQuery("SELECT rowid," + column + " FROM " + table, new String[0])) {
                while (cursor.moveToNext()) {
                    ContentValues v = new ContentValues();
                    v.put(
                            column + "_fold",
                            (cursor.isNull(1) ? "" : cursor.getString(1)).toLowerCase(Locale.ROOT));
                    d.update(table, v, "rowid=?", new String[] {"" + cursor.getLong(0)});
                }
            }
        }
    }

    private void videos(SQLiteDatabase d) {
        for (String definition :
                new String[] {
                    "video_url TEXT DEFAULT ''",
                    "video_platform TEXT DEFAULT ''",
                    "video_duration INTEGER DEFAULT 0",
                    "video_stage TEXT DEFAULT ''",
                    "auto_summary INTEGER DEFAULT 0"
                }) d.execSQL("ALTER TABLE meetings ADD COLUMN " + definition);
    }

    private void languages(SQLiteDatabase d) {
        d.execSQL("ALTER TABLE meetings ADD COLUMN asr_language TEXT NOT NULL DEFAULT 'ru'");
    }

    @Override
    public void onOpen(SQLiteDatabase d) {
        super.onOpen(d);
        // Additive candidate extension: retain user_version=4 so the accepted
        // 0.13.4 helper can still open the encrypted database after a rollback.
        d.beginTransaction();
        try {
            boolean present = false, hasAsrEngine = false, hasAuthorization = false, hasReference = false;
            try (Cursor c = d.rawQuery("PRAGMA table_info(meetings)", null)) {
                while (c.moveToNext()) {
                    String name = c.getString(1);
                    if ("diarization_engine".equals(name)) present = true;
                    if ("asr_engine".equals(name)) hasAsrEngine = true;
                    if ("video_authorized".equals(name)) hasAuthorization = true;
                    if ("video_reference".equals(name)) hasReference = true;
                }
            }
            if (!hasAuthorization)
                d.execSQL("ALTER TABLE meetings ADD COLUMN video_authorized INTEGER NOT NULL DEFAULT 0");
            if (!hasReference)
                d.execSQL("ALTER TABLE meetings ADD COLUMN video_reference TEXT NOT NULL DEFAULT ''");
            boolean hasJoin = false;
            try (Cursor c = d.rawQuery("PRAGMA table_info(words)", null)) {
                while (c.moveToNext()) if ("join_prev".equals(c.getString(1))) hasJoin = true;
            }
            if (!hasJoin)
                d.execSQL("ALTER TABLE words ADD COLUMN join_prev INTEGER NOT NULL DEFAULT 0");
            if (!hasAsrEngine) {
                d.execSQL(
                        "ALTER TABLE meetings ADD COLUMN asr_engine TEXT NOT NULL DEFAULT"
                                + " 'legacy'");
                // Empty CTC output still has a durable part. Never mix model versions.
                d.execSQL(
                        "UPDATE meetings SET asr_engine=? WHERE asr_done=0 AND NOT EXISTS "
                                + "(SELECT 1 FROM parts WHERE mid=meetings.id) AND NOT EXISTS "
                                + "(SELECT 1 FROM turns WHERE mid=meetings.id)",
                        new Object[] {CURRENT_ASR});
            }
            if (!present)
                d.execSQL(
                        "ALTER TABLE meetings ADD COLUMN diarization_engine TEXT NOT NULL DEFAULT"
                                + " 'cam++'");
            // Private SQLCipher staging. A live draft is not a resumable offline CTC part.
            d.execSQL(
                    "CREATE TABLE IF NOT EXISTS live_words(mid TEXT REFERENCES meetings(id) ON"
                        + " DELETE CASCADE,idx INTEGER,start INTEGER,end INTEGER,speaker INTEGER,"
                        + " text TEXT,PRIMARY KEY(mid,idx))");
            d.execSQL(
                    "CREATE TABLE IF NOT EXISTS speaker_segments(mid TEXT REFERENCES meetings(id)"
                        + " ON DELETE CASCADE,idx INTEGER,start INTEGER NOT NULL,end INTEGER NOT"
                        + " NULL,speaker INTEGER NOT NULL CHECK(speaker BETWEEN 1 AND 8),PRIMARY"
                        + " KEY(mid,idx))");
            d.execSQL(
                    "CREATE INDEX IF NOT EXISTS speaker_segment_time ON"
                            + " speaker_segments(mid,start,end)");
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
    }

    @Override
    public void onUpgrade(SQLiteDatabase d, int a, int b) {
        if (a < 1 || b > 4) throw new IllegalStateException("Unknown voice database version");
        if (a < 2) folded(d);
        if (a < 3) videos(d);
        if (a < 4) languages(d);
    }

    public static boolean busy(String state) {
        return state.equals("recording")
                || state.equals("paused")
                || state.equals("preparing")
                || state.equals("processing")
                || state.equals("summarizing")
                || state.equals("downloading");
    }

    public synchronized String create(String title, boolean diarize, int expected) {
        return create(title, diarize, expected, "ru");
    }

    public synchronized String create(
            String title, boolean diarize, int expected, String language) {
        return create(title, diarize, expected, language, CURRENT_ASR);
    }

    private static void validateAsr(String engine, String language) {
        // The model catalogue checks the exact supported TinyASR languages before dispatch.
        if (TINY_ASR.equals(engine)) {
            if (language == null || !language.matches("[a-z]{2,3}(?:-[a-zA-Z]{2,12})?"))
                throw new IllegalArgumentException("Invalid TinyASR language");
        } else if (!CURRENT_ASR.equals(engine)
                || !dev.pocketllama.core.SpeechLanguage.valid(language))
            throw new IllegalArgumentException("Invalid speech language");
    }

    synchronized String create(
            String title, boolean diarize, int expected, String language, String asrEngine) {
        validateAsr(asrEngine, language);
        String id = UUID.randomUUID().toString();
        ContentValues v = new ContentValues();
        v.put("id", id);
        v.put("title", title);
        v.put("title_fold", title.toLowerCase(Locale.ROOT));
        v.put("created", System.currentTimeMillis());
        v.put("diarize", diarize ? 1 : 0);
        v.put("expected", expected);
        v.put("asr_language", language);
        v.put("asr_engine", asrEngine);
        v.put(
                "diarization_engine",
                expected > 1 ? SpeakerDiarization.LEGACY : SpeakerDiarization.NEMOTRON);
        getWritableDatabase().insertOrThrow("meetings", null, v);
        return id;
    }

    public boolean hasParts(String id) {
        try (Cursor parts =
                getReadableDatabase()
                        .rawQuery("SELECT 1 FROM parts WHERE mid=? LIMIT 1", new String[] {id})) {
            return parts.moveToFirst();
        }
    }

    private boolean hasTurns(String id) {
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery("SELECT 1 FROM turns WHERE mid=? LIMIT 1", new String[] {id})) {
            return c.moveToFirst();
        }
    }

    public static final class RecordingSource {
        final String uri, video;
        final long samples;

        private RecordingSource(JSONObject meeting) {
            uri = meeting.optString("source_uri");
            video = meeting.optString("video_url");
            samples = meeting.optLong("samples");
        }
    }

    /**
     * Validate, reset (only when requested), and assign the recognition locale in the same write
     * transaction. A stale control must not silently clear partial words or edits.
     */
    public RecordingSource prepareRecognition(
            String id,
            boolean diarize,
            int expected,
            String requestedEngine,
            boolean restart,
            String language)
            throws Exception {
        return prepareRecognition(id, diarize, expected, requestedEngine, restart, language, null);
    }

    RecordingSource prepareRecognition(
            String id,
            boolean diarize,
            int expected,
            String requestedEngine,
            boolean restart,
            String language,
            String requestedAsr)
            throws Exception {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (anyBusy()) throw new IOException("Сначала завершите текущую задачу");
            JSONObject current;
            try (Cursor c =
                    db.rawQuery(
                            "SELECT"
                                + " diarization_engine,asr_engine,asr_done,speakers_done,diarize,expected,asr_language,source_uri,"
                                + VIDEO_LINK + " AS video_url,samples"
                                + " FROM meetings WHERE id=?",
                            new String[] {id})) {
                if (!c.moveToFirst()) throw new IOException("Запись не найдена");
                current = row(c);
            }
            String engine =
                    requestedEngine == null
                            ? current.getString("diarization_engine")
                            : requestedEngine;
            if (restart && FASTDIAR.equals(engine))
                engine = expected > 1 ? SpeakerDiarization.LEGACY : SpeakerDiarization.NEMOTRON;
            validateSettings(engine, expected);
            String previous = current.getString("asr_engine");
            String oldLanguage = current.getString("asr_language");
            if (!restart && !CURRENT_ASR.equals(previous) && !TINY_ASR.equals(previous))
                throw new IOException("Для перехода на GigaAM v4 выберите «Распознать заново».");
            String asr = requestedAsr == null ? (restart ? CURRENT_ASR : previous) : requestedAsr;
            if (requestedAsr == null && TINY_ASR.equals(asr)) language = oldLanguage;
            validateAsr(asr, language);
            boolean changed = !sameSettings(current, diarize, expected, engine)
                    || !previous.equals(asr)
                    || TINY_ASR.equals(asr) && !language.equals(oldLanguage);
            boolean partial = !restart && hasParts(id);
            boolean complete = !restart && current.optInt("asr_done") != 0;
            if (!restart
                    && (complete
                            || (changed
                                    && (partial
                                            || current.optInt("speakers_done") != 0
                                            || hasTurns(id)))))
                throw new IOException("Чтобы изменить параметры, выберите «Распознать заново».");
            String locale = partial ? oldLanguage : language;
            ContentValues values = new ContentValues();
            if (restart || changed) reset(db, id, values, restart, diarize, expected, engine);
            if (!previous.equals(asr)) values.put("asr_engine", asr);
            if (!locale.equals(oldLanguage)) values.put("asr_language", locale);
            if (values.size() > 0) update(id, values);
            db.setTransactionSuccessful();
            // Only immutable source fields are used for dispatch.
            return new RecordingSource(current);
        } finally {
            db.endTransaction();
        }
    }

    public static File audio(Context c, String id) {
        return dev.pocketllama.security.Vault.audio(c, id);
    }

    JSONObject recognitionJob(String id) throws JSONException {
        return meeting(
                id,
                "SELECT source_uri," + VIDEO_LINK + " AS video_url,asr_engine,asr_language,diarize,expected,diarization_engine,"
                        + "vad_done,speakers_done,asr_done,auto_summary FROM meetings WHERE id=?");
    }

    public JSONObject videoJob(String id) throws JSONException {
        return meeting(id, "SELECT video_url,video_reference,video_stage,video_duration,video_authorized"
                + " FROM meetings WHERE id=?");
    }

    /** SRT needs the existence check, but never a potentially large summary or source URI. */
    JSONObject exportMetadata(String id, String format) throws JSONException {
        if ("srt".equals(format)) return meeting(id, "SELECT id FROM meetings WHERE id=?");
        if ("md".equals(format))
            return meeting(id, "SELECT title,summary," + VIDEO_LINK + " AS video_url FROM meetings WHERE id=?");
        if ("json".equals(format))
            return meeting(
                    id,
                    "SELECT title,created,samples,summary," + VIDEO_LINK + " AS video_url,video_platform FROM meetings"
                            + " WHERE id=?");
        throw new IllegalArgumentException("Неизвестный формат");
    }

    /**
     * Read status and its dependent flags at one SQLite snapshot. The UI needs source types. Keep
     * import handles and full video URLs inside native open, download and export operations.
     */
    JSONObject studio(String id) throws JSONException {
        return meeting(
                id,
                "SELECT id,title,created,samples,state,detail,progress,summary,summary_key,"
                    + "diarize,expected,vad_done,speakers_done,asr_done,asr_engine,asr_language,diarization_engine,video_platform,video_stage,video_url<>''"
                    + " AS video,source_uri<>'' AS imported,(SELECT count(*) FROM turns WHERE"
                    + " mid=m.id) AS turnCount,asr_done=0 AND EXISTS(SELECT 1 FROM parts WHERE"
                    + " mid=m.id) AS hasParts,state='interrupted' AND EXISTS(SELECT 1 FROM notes"
                    + " WHERE mid=m.id AND pass="
                        + PENDING_SUMMARY
                        + " AND idx=0 AND text IS NOT NULL) AS summaryPending"
                        + " FROM meetings m WHERE m.id=?");
    }

    public String title(String id) {
        return scalar(id, "SELECT title FROM meetings WHERE id=?");
    }

    String summary(String id) {
        return scalar(id, "SELECT summary FROM meetings WHERE id=?");
    }

    public JSONObject summaryForIndex(String id) throws JSONException {
        return meeting(id, "SELECT title,summary FROM meetings WHERE id=?");
    }

    String videoUrl(String id) {
        return scalar(id, "SELECT " + VIDEO_LINK + " FROM meetings WHERE id=?");
    }

    boolean isVideo(String id) {
        return "1".equals(scalar(id, "SELECT video_url<>'' FROM meetings WHERE id=?"));
    }

    boolean transcribed(String id) {
        return "1".equals(scalar(id, "SELECT asr_done<>0 FROM meetings WHERE id=?"));
    }

    boolean videoForSummary(String id) throws IOException {
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                "SELECT asr_done, video_url<>'', EXISTS(SELECT 1 FROM turns WHERE"
                                        + " mid=m.id) FROM meetings m WHERE id=?",
                                new String[] {id})) {
            if (!c.moveToFirst()) throw new IOException("Запись не найдена");
            if (c.getInt(0) == 0) throw new IOException("Сначала завершите распознавание");
            if (c.getInt(2) == 0) throw new IOException("В записи не найдена речь для конспекта");
            return c.getInt(1) != 0;
        }
    }

    private JSONObject meeting(String id, String query) throws JSONException {
        try (Cursor c = getReadableDatabase().rawQuery(query, new String[] {id})) {
            if (!c.moveToFirst()) throw new IllegalArgumentException("Запись не найдена");
            return row(c);
        }
    }

    static JSONObject row(Cursor c) throws JSONException {
        JSONObject j = new JSONObject();
        for (int i = 0; i < c.getColumnCount(); i++) {
            if (c.getType(i) == Cursor.FIELD_TYPE_INTEGER) j.put(c.getColumnName(i), c.getLong(i));
            else if (c.getType(i) == Cursor.FIELD_TYPE_FLOAT)
                j.put(c.getColumnName(i), c.getDouble(i));
            else j.put(c.getColumnName(i), c.getString(i));
        }
        return j;
    }

    private static final String ACTIVE =
            "state IN ('recording','paused','preparing','processing','summarizing','downloading')";

    public boolean anyBusy() {
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery("SELECT 1 FROM meetings WHERE " + ACTIVE + " LIMIT 1", null)) {
            return c.moveToFirst();
        }
    }

    public String currentState(String id) {
        return scalar(id, "SELECT state FROM meetings WHERE id=?");
    }

    private String scalar(String id, String sql) {
        try (Cursor c = getReadableDatabase().rawQuery(sql, new String[] {id})) {
            if (!c.moveToFirst()) throw new IllegalArgumentException("Запись не найдена");
            return c.isNull(0) ? "" : c.getString(0);
        }
    }

    // One conditional write claims this row and the cross-process job slot.
    // A service dispatched just before deletion must not create an orphan audio file.
    public void startJob(String id, String state) throws IOException {
        if (!busy(state)) throw new IllegalArgumentException("Invalid job state");
        int claimed =
                getWritableDatabase()
                        .update(
                                "meetings",
                                status(state, "Подготовка…", 0),
                                "id=? AND NOT EXISTS (SELECT 1 FROM meetings WHERE " + ACTIVE + ")",
                                new String[] {id});
        if (claimed != 1)
            throw new IOException(
                    anyBusy()
                            ? "Сначала завершите текущую запись или обработку"
                            : "Запись не найдена");
    }

    public void launchFailed(String id, String detail) {
        getWritableDatabase()
                .update(
                        "meetings",
                        status("interrupted", detail, 0),
                        "id=? AND NOT (" + ACTIVE + ")",
                        new String[] {id});
    }

    public void state(String id, String state, String detail, double progress) {
        update(id, status(state, detail, progress));
    }

    private static ContentValues status(String state, String detail, double progress) {
        ContentValues v = new ContentValues();
        v.put("state", state);
        v.put("detail", detail);
        v.put("progress", progress);
        v.put("heartbeat", System.currentTimeMillis());
        return v;
    }

    public void update(String id, ContentValues values) {
        getWritableDatabase().update("meetings", values, "id=?", new String[] {id});
    }

    public void flag(String id, String field, boolean value) {
        if (!Arrays.asList("vad_done", "speakers_done", "asr_done").contains(field))
            throw new IllegalArgumentException();
        ContentValues v = new ContentValues();
        v.put(field, value ? 1 : 0);
        update(id, v);
    }

    public void samples(String id, long samples) {
        ContentValues v = new ContentValues();
        v.put("samples", samples);
        v.put("heartbeat", System.currentTimeMillis());
        update(id, v);
    }

    private static ContentValues titleValues(String title) {
        int end = Math.min(120, title.length());
        if (end > 0 && Character.isHighSurrogate(title.charAt(end - 1))) end--;
        String trimmed = title.substring(0, end);
        ContentValues v = new ContentValues();
        v.put("title", trimmed);
        v.put("title_fold", trimmed.toLowerCase(Locale.ROOT));
        return v;
    }

    public void rename(String id, String title) {
        update(id, titleValues(title));
    }

    public void videoMetadata(String id, String title, String platform, long durationMs) {
        ContentValues values = titleValues(title);
        values.put("video_platform", platform);
        values.put("video_duration", durationMs);
        update(id, values);
    }

    public void videoReady(String id, long samples) {
        videoReady(id, samples, "");
    }

    public void videoReady(String id, long samples, String mp4Status) {
        ContentValues values = new ContentValues();
        values.put("samples", samples);
        values.put("video_stage", "ready" + mp4Status);
        values.put("state", "ready");
        values.put("detail", "Аудио сохранено. Переходим к распознаванию речи.");
        values.put("progress", 0);
        values.put("heartbeat", System.currentTimeMillis());
        update(id, values);
    }

    private void correct(String id, String table, ContentValues row) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (anyBusy()) throw new IllegalStateException("Сначала завершите текущую задачу");
            if (db.insertWithOnConflict(table, null, row, SQLiteDatabase.CONFLICT_REPLACE) < 0)
                throw new IllegalStateException("Не удалось выполнить действие");
            clearSummary(id);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public void name(String id, int speaker, String name) {
        ContentValues v = new ContentValues();
        v.put("mid", id);
        v.put("speaker", speaker);
        v.put("name", name.substring(0, Math.min(80, name.length())));
        correct(id, "names", v);
    }

    private static String defaultSpeaker(int number) {
        return number == 0
                ? dev.pocketllama.I18n.t("Спикер не определён")
                : dev.pocketllama.I18n.t("Спикер ") + number;
    }

    /** One request-scoped projection shared by the transcript, summary and export readers. */
    public static final class Speakers {
        private final String[] names = new String[13];

        private Speakers() {
            for (int i = 0; i < names.length; i++) names[i] = defaultSpeaker(i);
        }

        public String get(int number) {
            return number >= 0 && number < names.length ? names[number] : defaultSpeaker(number);
        }

        public JSONArray json() {
            JSONArray result = new JSONArray();
            for (String name : names) result.put(name);
            return result;
        }
    }

    public Speakers speakers(String id) {
        Speakers result = new Speakers();
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                "SELECT speaker,name FROM names WHERE mid=?", new String[] {id})) {
            while (c.moveToNext()) {
                int n = c.getInt(0);
                if (n >= 0 && n < result.names.length && !c.isNull(1) && !c.getString(1).isEmpty())
                    result.names[n] = c.getString(1);
            }
        }
        return result;
    }

    public String speaker(String id, int n) {
        return speakers(id).get(n);
    }

    // The previous summary and its signature stay paired until a new job succeeds.
    // Non-negative passes store notes, content-addressed checkpoints start at -2.
    private static final int PENDING_SUMMARY = -1;

    public boolean summaryPending(String id) {
        return note(id, PENDING_SUMMARY, 0) != null;
    }

    public void prepareSummary(String id, String signature, boolean restart) throws Exception {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            JSONObject row = meeting(id, "SELECT state,summary_key FROM meetings WHERE id=?");
            if (!"summarizing".equals(row.optString("state")))
                throw new IOException("Задача прервана");
            String pending = note(id, PENDING_SUMMARY, 0);
            // Old builds keyed checkpoints on the meeting row. Accept them on
            // the first resume, then pin this run independently of the displayed text.
            String current = pending == null ? row.optString("summary_key") : pending;
            if (restart || !signature.equals(current))
                db.delete("notes", "mid=?", new String[] {id});
            note(id, PENDING_SUMMARY, 0, signature);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** Save a completed extract without exposing a pending job on cancellation or process death. */
    public void publishHighlights(String id, String signature, String result) throws Exception {
        commitSummary(id, signature, result, true);
    }

    public void publishSummary(String id, String signature, String result) throws Exception {
        commitSummary(id, signature, result, false);
    }

    private void commitSummary(String id, String signature, String result, boolean highlights)
            throws Exception {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if ((!highlights && !signature.equals(note(id, PENDING_SUMMARY, 0)))
                    || result == null
                    || result.trim().isEmpty()) throw new IOException("Задача прервана");
            ContentValues values = new ContentValues();
            values.put("summary", result);
            values.put("summary_key", signature);
            values.put("state", "done");
            values.put("progress", 1);
            values.put("heartbeat", System.currentTimeMillis());
            values.put(
                    "detail", "Конспект готов. Ссылки [#] ведут к номерам реплик в расшифровке.");
            if (db.update("meetings", values, "id=? AND state='summarizing'", new String[] {id})
                    != 1) throw new IOException("Задача прервана");
            if (highlights) db.delete("notes", "mid=?", new String[] {id});
            else
                db.delete(
                        "notes",
                        "mid=? AND pass=? AND idx=0",
                        new String[] {id, Integer.toString(PENDING_SUMMARY)});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public void clearSummary(String id) {
        getWritableDatabase().delete("notes", "mid=?", new String[] {id});
        ContentValues v = new ContentValues();
        v.put("summary", "");
        v.put("summary_key", "");
        update(id, v);
    }

    private static boolean sameSettings(
            JSONObject meeting, boolean diarize, int expected, String engine) throws JSONException {
        return meeting.getInt("diarize") == (diarize ? 1 : 0)
                && meeting.getInt("expected") == expected
                && engine.equals(meeting.getString("diarization_engine"));
    }

    private static void validateSettings(String engine, int expected) throws IOException {
        if (!SpeakerDiarization.supported(engine) || expected < 0 || expected > 12)
            throw new IllegalArgumentException("Invalid speaker settings");
        if (SpeakerDiarization.NEMOTRON.equals(engine) && expected > 1)
            throw new IOException(
                    "Nemotron определяет число спикеров автоматически (до 8). Для заданного лимита"
                            + " выберите CAM++");
    }

    private static void reset(
            SQLiteDatabase db,
            String id,
            ContentValues values,
            boolean restart,
            boolean diarize,
            int expected,
            String engine) {
        String[] args = {id};
        for (String table :
                new String[] {
                    "embeddings",
                    "speaker_segments",
                    "words",
                    "turns",
                    "parts",
                    "notes",
                    "names",
                    "edits"
                }) db.delete(table, "mid=?", args);
        if (restart) {
            db.delete("regions", "mid=?", args);
            values.put("vad_done", 0);
            values.put("progress", 0);
        }
        values.put("diarize", diarize ? 1 : 0);
        values.put("expected", expected);
        values.put("diarization_engine", engine);
        values.put("speakers_done", 0);
        values.put("asr_done", 0);
        values.put("summary", "");
        values.put("summary_key", "");
    }

    public Cursor regions(String id) {
        return getReadableDatabase()
                .rawQuery(
                        "SELECT idx,start,end FROM regions WHERE mid=? ORDER BY idx",
                        new String[] {id});
    }

    public void region(String id, int idx, long start, long end) {
        ContentValues v = new ContentValues();
        v.put("mid", id);
        v.put("idx", idx);
        v.put("start", start);
        v.put("end", end);
        getWritableDatabase()
                .insertWithOnConflict("regions", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public void embedding(String id, int idx, long start, long end, float[] vector) {
        ByteBuffer b = ByteBuffer.allocate(vector.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (float x : vector) b.putFloat(x);
        ContentValues v = new ContentValues();
        v.put("mid", id);
        v.put("idx", idx);
        v.put("start", start);
        v.put("end", end);
        v.put("vector", b.array());
        getWritableDatabase()
                .insertWithOnConflict("embeddings", null, v, SQLiteDatabase.CONFLICT_IGNORE);
    }

    public static float[] vector(byte[] b) {
        FloatBuffer f = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
        float[] v = new float[f.remaining()];
        f.get(v);
        return v;
    }

    public int speakerAt(String id, long time) {
        if (time == Long.MAX_VALUE) return 0;
        if (FASTDIAR.equals(scalar(id, "SELECT diarization_engine FROM meetings WHERE id=?"))) {
            try (Cursor c =
                    getReadableDatabase()
                            .rawQuery(
                                    "SELECT speaker FROM words WHERE mid=? AND start<=? AND end>?"
                                        + " ORDER BY start DESC LIMIT 1",
                                    new String[] {id, Long.toString(time), Long.toString(time)})) {
                return c.moveToFirst() ? c.getInt(0) : 0;
            }
        }
        return labels(getReadableDatabase(), id, new long[] {time}, time, time + 1).at(0);
    }

    private static WordSpeakers labels(
            SQLiteDatabase db, String id, long[] times, long start, long end) {
        boolean neural;
        try (Cursor c =
                db.rawQuery(
                        "SELECT diarization_engine FROM meetings WHERE id=?", new String[] {id})) {
            neural = c.moveToFirst() && SpeakerDiarization.NEMOTRON.equals(c.getString(0));
        }
        WordSpeakers result = new WordSpeakers(times, neural);
        String sql =
                neural
                        ? "SELECT start,end,speaker FROM speaker_segments"
                        : "SELECT start,end,speaker,score FROM embeddings";
        try (Cursor c =
                db.rawQuery(
                        sql + " WHERE mid=? AND start<? AND end>?",
                        new String[] {id, Long.toString(end), Long.toString(start)})) {
            while (c.moveToNext())
                result.add(c.getLong(0), c.getLong(1), c.getInt(2), neural ? 1 : c.getDouble(3));
        }
        return result;
    }

    public void speakerSegments(String id, List<SpeakerDiarization.Segment> segments) {
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            d.delete("speaker_segments", "mid=?", new String[] {id});
            int index = 0;
            for (SpeakerDiarization.Segment s : segments) {
                ContentValues v = new ContentValues();
                v.put("mid", id);
                v.put("idx", index++);
                v.put("start", s.startMs);
                v.put("end", s.endMs);
                v.put("speaker", s.speaker);
                d.insertOrThrow("speaker_segments", null, v);
            }
            flag(id, "speakers_done", true);
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
    }

    void stageLiveWords(
            String id, int index, List<SpeechRecognizer.Word> words, List<Integer> speakers)
            throws IOException {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            String state = currentState(id);
            if (!"recording".equals(state) && !"paused".equals(state))
                throw new IOException("Recording closed");
            for (int i = 0; i < words.size(); i++) {
                SpeechRecognizer.Word w = words.get(i);
                ContentValues values = new ContentValues();
                values.put("mid", id);
                values.put("idx", index++);
                values.put("start", w.startMs);
                values.put("end", w.endMs);
                values.put("speaker", speakers.get(i));
                values.put("text", w.text);
                db.insertOrThrow("live_words", null, values);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /**
     * Called by the recorder only, after durable audio close. The state transition also fences late
     * packets from a timed-out worker. Empty, partial or failed streams remain retriable.
     */
    void finishRecording(String id, boolean complete, String reason) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (complete && !hasWords(db, id) && !hasTurns(id) && !hasParts(id)) {
                db.execSQL(
                        "INSERT INTO words(mid,part,idx,start,end,speaker,text) SELECT"
                            + " mid,0,idx,start,end,speaker,text FROM live_words WHERE mid=?",
                        new Object[] {id});
                complete = hasWords(db, id);
            } else complete = false;
            db.delete("live_words", "mid=?", new String[] {id});
            if (complete) {
                rebuildTurns(db, id);
                boolean labeled;
                try (Cursor c = db.rawQuery(
                        "SELECT 1 FROM words WHERE mid=? AND speaker>0 LIMIT 1", new String[] {id})) {
                    labeled = c.moveToFirst();
                }
                ContentValues values = status(
                        "done", labeled ? "GigaAM v4 · FASTDIAR Medium" : "GigaAM v4", 1);
                values.put("asr_done", 1);
                values.put("speakers_done", labeled ? 1 : 0);
                values.put("asr_engine", LIVE_ASR);
                values.put("diarization_engine", labeled ? FASTDIAR : SpeakerDiarization.NEMOTRON);
                update(id, values);
            } else state(id, "ready", reason, 0);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public boolean partDone(String id, int idx) {
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                "SELECT 1 FROM parts WHERE mid=? AND idx=?",
                                new String[] {id, "" + idx})) {
            return c.moveToFirst();
        }
    }

    public void part(
            String id,
            int idx,
            List<SpeechRecognizer.Word> words,
            boolean diarize,
            long coreStart,
            long coreEnd)
            throws Exception {
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            d.delete("words", "mid=? AND part=?", new String[] {id, "" + idx});
            int n = 0;
            String lastText = "";
            long lastEnd = -10000;
            try (Cursor c =
                    d.rawQuery(
                            "SELECT text,end FROM words WHERE mid=? AND part<? ORDER BY part"
                                    + " DESC,idx DESC LIMIT 1",
                            new String[] {id, "" + idx})) {
                if (c.moveToFirst()) {
                    lastText = c.getString(0);
                    lastEnd = c.getLong(1);
                }
            }
            long[] times = new long[words.size()];
            int index = 0;
            for (SpeechRecognizer.Word word : words)
                times[index++] = (word.startMs + word.endMs) / 2;
            WordSpeakers speakers =
                    diarize && !words.isEmpty() ? labels(d, id, times, coreStart, coreEnd) : null;
            index = 0;
            for (SpeechRecognizer.Word w : words) {
                int word = index++;
                long midpoint = times[word];
                if (midpoint < coreStart || midpoint >= coreEnd) continue;
                // A repeated joined character can start exactly where the previous one ends.
                if (n == 0 && w.text.equalsIgnoreCase(lastText)
                        && (w.startMs < lastEnd || !w.joinPrevious && w.startMs == lastEnd)) continue;
                ContentValues v = new ContentValues();
                v.put("mid", id);
                v.put("part", idx);
                v.put("idx", n++);
                v.put("start", w.startMs);
                v.put("end", w.endMs);
                v.put("speaker", speakers != null ? speakers.forWord(word, w.startMs, w.endMs) : 1);
                v.put("text", w.text);
                if (w.joinPrevious) v.put("join_prev", 1);
                d.insertOrThrow("words", null, v);
                lastText = w.text;
                lastEnd = w.endMs;
            }
            ContentValues v = new ContentValues();
            v.put("mid", id);
            v.put("idx", idx);
            d.insertWithOnConflict("parts", null, v, SQLiteDatabase.CONFLICT_IGNORE);
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
    }

    private static final java.util.regex.Pattern PUNCTUATION =
            java.util.regex.Pattern.compile("^[.,!?;:]+$");

    public void rebuildTurns(String id) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            rebuildTurns(db, id);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    void restorePartialTurns(String id) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (hasWords(db, id)) rebuildTurns(db, id);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** Readers see either the previous checkpoint or a complete set of turns with the done flag. */
    public void finishRecognition(String id) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (hasWords(db, id)) rebuildTurns(db, id);
            ContentValues values = new ContentValues();
            values.put("asr_done", 1);
            values.put("state", "done");
            values.put("detail", "Расшифровка готова. Можно слушать реплики и создать конспект.");
            values.put("progress", 1);
            values.put("heartbeat", System.currentTimeMillis());
            update(id, values);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private void rebuildTurns(SQLiteDatabase d, String id) {
        d.delete("turns", "mid=?", new String[] {id});
        int idx = 1, speaker = -1;
        long start = 0, end = 0;
        StringBuilder text = new StringBuilder();
        try (Cursor c =
                d.rawQuery(
                        "SELECT start,end,speaker,text,join_prev FROM words WHERE mid=? ORDER BY"
                                + " part,idx",
                        new String[] {id})) {
            while (c.moveToNext()) {
                long s = c.getLong(0), e = c.getLong(1);
                int sp = c.getInt(2);
                String t = c.getString(3);
                if (text.length() > 0 && (sp != speaker || s - end > 1800 || e - start > 20000)) {
                    turn(d, id, idx++, start, end, speaker, text.toString());
                    text.setLength(0);
                }
                if (text.length() == 0) {
                    start = s;
                    speaker = sp;
                } else if (c.getInt(4) == 0 && !PUNCTUATION.matcher(t).matches()) text.append(' ');
                text.append(t);
                end = e;
            }
        }
        if (text.length() > 0) turn(d, id, idx, start, end, speaker, text.toString());
    }

    private void turn(
            SQLiteDatabase d, String id, int idx, long start, long end, int speaker, String text) {
        ContentValues v = new ContentValues();
        v.put("mid", id);
        v.put("idx", idx);
        v.put("start", start);
        v.put("end", end);
        v.put("speaker", speaker);
        v.put("text", text);
        v.put("text_fold", text.toLowerCase(Locale.ROOT));
        d.insertOrThrow("turns", null, v);
    }

    public Cursor turns(String id) {
        return getReadableDatabase()
                .rawQuery(
                        "SELECT"
                            + " t.idx,t.start,t.end,COALESCE(e.speaker,t.speaker),COALESCE(e.text,t.text)"
                            + " FROM turns t LEFT JOIN edits e ON e.mid=t.mid AND e.idx=t.idx WHERE"
                            + " t.mid=? ORDER BY t.idx",
                        new String[] {id});
    }

    public void editTurn(String id, int idx, int speaker, String text) {
        ContentValues v = new ContentValues();
        v.put("mid", id);
        v.put("idx", idx);
        v.put("speaker", speaker);
        v.put("text", text.substring(0, Math.min(8000, text.length())));
        v.put(
                "text_fold",
                text.substring(0, Math.min(8000, text.length())).toLowerCase(Locale.ROOT));
        correct(id, "edits", v);
    }

    public String note(String id, int pass, int idx) {
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                "SELECT text FROM notes WHERE mid=? AND pass=? AND idx=?",
                                new String[] {id, "" + pass, "" + idx})) {
            return c.moveToFirst() ? c.getString(0) : null;
        }
    }

    public void note(String id, int pass, int idx, String text) {
        ContentValues v = new ContentValues();
        v.put("mid", id);
        v.put("pass", pass);
        v.put("idx", idx);
        v.put("text", text);
        if (getWritableDatabase()
                        .insertWithOnConflict("notes", null, v, SQLiteDatabase.CONFLICT_REPLACE)
                < 0) throw new IllegalStateException("Не удалось выполнить действие");
    }

    public Cursor notes(String id, int pass) {
        return getReadableDatabase()
                .rawQuery(
                        "SELECT idx,text FROM notes WHERE mid=? AND pass=? ORDER BY idx",
                        new String[] {id, "" + pass});
    }

    public void delete(Context c, String id) throws Exception {
        // Delete only if the same write also observes an idle row. The worker
        // claim above cannot interleave between this decision and the cascade.
        int deleted =
                getWritableDatabase()
                        .delete("meetings", "id=? AND NOT (" + ACTIVE + ")", new String[] {id});
        if (deleted != 1) {
            currentState(id); // Distinguish a missing recording from an active one.
            throw new IOException("Сначала остановите задачу");
        }
        audio(c, id).delete();
        File media = dev.pocketllama.video.VideoImportService.media(c, id);
        media.delete();
        new File(media.getParentFile(), media.getName() + ".part").delete();
        new File(media.getParentFile(), media.getName() + ".video").delete();
        new File(media.getParentFile(), media.getName() + ".video.part").delete();
    }

    public void recover(Context c, boolean workerAlive) throws Exception {
        if (VoiceState.busy) return;
        // The table also contains full summaries. Read only the interrupted job candidates.
        ArrayList<JSONObject> candidates = new ArrayList<>();
        SQLiteDatabase db = getWritableDatabase();
        try (Cursor cursor =
                db.rawQuery(
                        "SELECT id,state,progress,heartbeat,asr_done FROM meetings WHERE " + ACTIVE,
                        null)) {
            while (cursor.moveToNext()) candidates.add(row(cursor));
        }
        for (JSONObject job : candidates) {
            String state = job.getString("state"), id = job.getString("id");
            boolean recording = state.equals("recording") || state.equals("paused");
            if (VoiceState.busy
                    || (recording
                            ? VoiceState.recording
                            : state.equals("summarizing")
                                    ? VoiceState.busy
                                    : state.equals("downloading")
                                            ? dev.pocketllama.video.VideoImportService.alive(c)
                                            : workerAlive)) continue;
            // File repair may verify hours of PCM. Do not keep the database locked while reading.
            long repaired = -1;
            if (recording || state.equals("processing") || state.equals("preparing")) {
                File file = audio(c, id);
                if (file.exists())
                    try {
                        repaired = PcmFile.repair(file, dev.pocketllama.security.Vault.key(c));
                    } catch (IOException ignored) {
                        /* retain the last durable sample count */
                    }
            }
            db.beginTransaction();
            try {
                // A different process may have completed the job since the snapshot.
                try (Cursor current =
                        db.rawQuery(
                                "SELECT 1 FROM meetings WHERE id=? AND state=? AND"
                                        + " COALESCE(heartbeat,0)=CAST(? AS INTEGER)",
                                new String[] {id, state, job.optString("heartbeat", "0")})) {
                    if (!current.moveToFirst()) continue;
                }
                if (repaired >= 0) samples(id, repaired);
                if (recording) db.delete("live_words", "mid=?", new String[]{id});
                // A summary job never writes words. A legacy recording may only have turns.
                if (state.equals("processing") && job.optInt("asr_done") == 0 && hasWords(db, id))
                    rebuildTurns(db, id);
                state(
                        id,
                        "interrupted",
                        "Задача прервана. Запись и контрольные точки сохранены; можно продолжить.",
                        job.optDouble("progress"));
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        }
    }

    private static boolean hasWords(SQLiteDatabase db, String id) {
        try (Cursor c = db.rawQuery("SELECT 1 FROM words WHERE mid=? LIMIT 1", new String[] {id})) {
            return c.moveToFirst();
        }
    }

    public static String time(long ms) {
        long seconds = Math.max(0, ms / 1000);
        return String.format(
                java.util.Locale.ROOT,
                "%02d:%02d:%02d",
                seconds / 3600,
                (seconds / 60) % 60,
                seconds % 60);
    }
}
