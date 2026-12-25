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

    public JSONObject meeting(String id, boolean detail) throws Exception {
        JSONObject job = store.get(id);
        String summary = job.optString("summary");
        boolean video = !job.optString("video_url").isEmpty();
        job.put(
                "summaryNeedsUpdate",
                video
                        && !summary.isEmpty()
                        && !job.optString("summary_key").startsWith(videoPrefix));
        job.put("imported", video || !job.optString("source_uri").isEmpty());
        job.remove("source_uri");
        job.remove("summary_key");
        job.put("summaryTag", summary.length() + ":" + summary.hashCode());
        job.put("has_summary", !summary.isEmpty());
        job.put(
                "summaryPending",
                !summary.isEmpty()
                        && "interrupted".equals(job.optString("state"))
                        && store.summaryPending(id));
        job.put("turnCount", countTurns(id, ""));
        job.put("hasParts", job.optInt("asr_done") == 0 && store.hasParts(id));
        if (detail) job.put("names", store.speakers(id).json());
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

    public JSONObject source(String id, int index) throws Exception {
        try (Cursor c =
                store.getReadableDatabase()
                        .rawQuery(
                                "SELECT"
                                    + " t.start,COALESCE(e.speaker,t.speaker),COALESCE(e.text,t.text)"
                                    + " FROM turns t LEFT JOIN edits e ON e.mid=t.mid AND"
                                    + " e.idx=t.idx WHERE t.mid=? AND t.idx=?",
                                new String[] {id, "" + index})) {
            if (!c.moveToFirst())
                throw new IOException(dev.pocketllama.I18n.t("Реплика не найдена"));
            return object(
                    "start",
                    c.getLong(0),
                    "name",
                    store.speaker(id, c.getInt(1)),
                    "text",
                    c.getString(2));
        }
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

    public JSONObject library(String query, int limit) throws Exception {
        limit = Math.max(50, Math.min(2000, limit));
        if (query.length() > 200) query = query.substring(0, 200);
        String where =
                query.isEmpty()
                        ? ""
                        : " WHERE m.title_fold LIKE ? ESCAPE '\\' OR EXISTS(SELECT 1 FROM turns t"
                              + " LEFT JOIN edits e ON e.mid=t.mid AND e.idx=t.idx WHERE t.mid=m.id"
                              + " AND COALESCE(e.text_fold,t.text_fold) LIKE ? ESCAPE '\\')";
        String like = pattern(query), next = Integer.toString(limit + 1);
        String[] args = query.isEmpty() ? new String[] {next} : new String[] {like, like, next};
        JSONArray rows = new JSONArray();
        boolean more = false;
        try (Cursor c =
                store.getReadableDatabase()
                        .rawQuery(
                                "SELECT"
                                    + " m.id,m.title,m.created,m.samples,m.state,m.progress,m.asr_done,length(m.summary)>0,(SELECT"
                                    + " count(DISTINCT COALESCE(e.speaker,t.speaker)) FROM turns t"
                                    + " LEFT JOIN edits e ON e.mid=t.mid AND e.idx=t.idx WHERE"
                                    + " t.mid=m.id AND"
                                    + " COALESCE(e.speaker,t.speaker)>0),m.video_platform,m.video_url<>''"
                                    + " FROM meetings m"
                                        + where
                                        + " ORDER BY m.created DESC LIMIT ?",
                                args)) {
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
        return object("items", rows, "more", more, "query", query);
    }
}
