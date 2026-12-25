package dev.pocketllama.voice;

import static dev.pocketllama.UiMessage.object;

import android.database.Cursor;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Locale;

/** Read-only Studio projections. No view, executor, or Activity state is retained. */
public final class VoiceQueries {
    private final VoiceStore store;
    private final String videoPrefix;
    private static final int PAGE = 100;
    private static final String JOIN =
            " FROM turns t LEFT JOIN edits e ON e.mid=t.mid AND e.idx=t.idx WHERE t.mid=?";
    private static final String TEXT_FILTER =
            " AND COALESCE(e.text_fold,t.text_fold) LIKE ? ESCAPE '\\'";

    public VoiceQueries(VoiceStore store, String videoVersion) {
        this.store = store;
        videoPrefix = videoVersion + "|video|";
    }

    /**
     * Send title, status and counters together. Only attach the summary and speaker directory if
     * this view does not already have the current text. An empty tag requests a full read after
     * opening, editing or resuming.
     */
    public JSONObject meeting(String id, String cachedTag) throws Exception {
        JSONObject job = store.studio(id);
        String summary = job.optString("summary");
        boolean video = job.optInt("video") != 0;
        job.put("video", video);
        boolean highlights = job.optString("summary_key").startsWith(TranscriptHighlights.PREFIX);
        job.put("highlights", highlights);
        job.put("summaryCheckpoint", job.optInt("summaryPending") != 0);
        job.put(
                "summaryNeedsUpdate",
                video
                        && !summary.isEmpty()
                        && !highlights
                        && !job.optString("summary_key").startsWith(videoPrefix));
        job.put("imported", video || job.optInt("imported") != 0);
        job.remove("summary_key");
        String tag =
                job.optInt("asr_done")
                        + ":"
                        + (summary.isEmpty() ? "" : dev.pocketllama.core.Digests.text(summary));
        job.put("summaryTag", tag);
        job.put("has_summary", !summary.isEmpty());
        job.put("summaryPending", !summary.isEmpty() && job.optInt("summaryPending") != 0);
        job.put("hasParts", job.optInt("hasParts") != 0);
        if (!tag.equals(cachedTag)) job.put("names", store.speakers(id).json());
        else job.remove("summary");
        return job;
    }

    public JSONObject sourceTurns(String id, long start) throws Exception {
        int before;
        try (Cursor c =
                store.getReadableDatabase()
                        .rawQuery(
                                "SELECT count(*) FROM turns WHERE mid=? AND end<=?",
                                new String[] {id, Long.toString(Math.max(0, start))})) {
            before = c.moveToFirst() ? c.getInt(0) : 0;
        }
        return turns(id, "", (before / PAGE) * PAGE);
    }

    /**
     * A citation identifies a turn, not a time. Overlapping speakers can have identical timestamps
     * on opposite sides of a page boundary. Count rows preceding the requested primary key even
     * when legacy IDs have gaps.
     */
    public JSONObject citation(String id, int index) throws Exception {
        int before;
        try (Cursor c =
                store.getReadableDatabase()
                        .rawQuery(
                                "SELECT (SELECT count(*) FROM turns p WHERE p.mid=t.mid AND"
                                        + " p.idx<t.idx) FROM turns t WHERE t.mid=? AND t.idx=?",
                                new String[] {id, Integer.toString(index)})) {
            if (!c.moveToFirst())
                throw new IOException(dev.pocketllama.I18n.t("Реплика не найдена"));
            before = c.getInt(0);
        }
        return turns(id, "", (before / PAGE) * PAGE);
    }

    private int countTurns(String id, String query) {
        boolean all = query.isEmpty();
        String from = all ? " FROM turns WHERE mid=?" : JOIN + TEXT_FILTER;
        String[] args = all ? new String[] {id} : new String[] {id, pattern(query)};
        try (Cursor c = store.getReadableDatabase().rawQuery("SELECT count(*)" + from, args)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    public JSONObject turns(String id, String query, int offset) throws Exception {
        offset = Math.max(0, offset);
        if (query.length() > 200) query = query.substring(0, 200);
        String where = query.isEmpty() ? "" : TEXT_FILTER;
        ArrayList<String> args = new ArrayList<>();
        args.add(id);
        if (!query.isEmpty()) args.add(pattern(query));
        args.add(Integer.toString(PAGE));
        args.add(Integer.toString(offset));
        VoiceStore.Speakers names = store.speakers(id);
        JSONArray rows = new JSONArray();
        try (Cursor c =
                store.getReadableDatabase()
                        .rawQuery(
                                "SELECT"
                                    + " t.idx,t.start,t.end,COALESCE(e.speaker,t.speaker),COALESCE(e.text,t.text)"
                                        + JOIN
                                        + where
                                        + " ORDER BY t.idx LIMIT ? OFFSET ?",
                                args.toArray(new String[0]))) {
            while (c.moveToNext())
                rows.put(
                        object(
                                "index",
                                c.getInt(0),
                                "start",
                                c.getLong(1),
                                "end",
                                c.getLong(2),
                                "speaker",
                                c.getInt(3),
                                "text",
                                c.getString(4),
                                "name",
                                names.get(c.getInt(3))));
        }
        return object(
                "id",
                id,
                "query",
                query,
                "offset",
                offset,
                "total",
                countTurns(id, query),
                "turns",
                rows);
    }

    private static String pattern(String input) {
        return "%" + escapeLike(input.toLowerCase(Locale.ROOT)) + "%";
    }

    private static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    public JSONObject library(String query, int limit, int offset) throws Exception {
        limit = Math.max(50, Math.min(200, limit));
        offset = Math.max(0, offset);
        if (query.length() > 200) query = query.substring(0, 200);
        String next = Integer.toString(limit + 1), skip = Integer.toString(offset);
        String[] args;
        if (query.isEmpty()) args = new String[] {next, skip};
        else {
            String like = pattern(query);
            args = new String[] {like, like, next, skip};
        }
        JSONArray rows = new JSONArray();
        boolean more = false;
        try (Cursor c =
                store.getReadableDatabase()
                        .rawQuery(VoiceLibrarySql.select(!query.isEmpty()), args)) {
            while (c.moveToNext()) {
                if (rows.length() >= limit) {
                    more = true;
                    break;
                }
                rows.put(
                        object(
                                "id",
                                c.getString(0),
                                "title",
                                c.getString(1),
                                "created",
                                c.getLong(2),
                                "samples",
                                c.getLong(3),
                                "state",
                                c.getString(4),
                                "progress",
                                c.getDouble(5),
                                "asr_done",
                                c.getInt(6),
                                "has_summary",
                                c.getInt(7) > 0,
                                "speakers",
                                c.getInt(8),
                                "video_platform",
                                c.getString(9),
                                "video",
                                c.getInt(10) > 0));
            }
        }
        return object("items", rows, "more", more, "offset", offset, "query", query);
    }
}
