package dev.pocketllama.voice;

/**
 * Page lightweight row IDs before counting edited speakers. The outer sort preserves timestamp
 * order even when the query planner changes how it visits the selected IDs.
 */
final class VoiceLibrarySql {
    private static final String MATCH =
            " WHERE m.title_fold LIKE ? ESCAPE '\\' OR EXISTS(SELECT 1 FROM turns t"
                    + " LEFT JOIN edits e ON e.mid=t.mid AND e.idx=t.idx WHERE t.mid=m.id"
                    + " AND COALESCE(e.text_fold,t.text_fold) LIKE ? ESCAPE '\\')";
    private static final String ORDER = " ORDER BY m.created DESC,m.rowid";
    private static final String FIELDS =
            "SELECT m.id,m.title,m.created,m.samples,m.state,m.progress,m.asr_done,"
                    + "length(m.summary)>0,(SELECT count(DISTINCT COALESCE(e.speaker,t.speaker))"
                    + " FROM turns t LEFT JOIN edits e ON e.mid=t.mid AND e.idx=t.idx"
                    + " WHERE t.mid=m.id AND COALESCE(e.speaker,t.speaker)>0),"
                    + "m.video_platform,m.video_url<>'' FROM meetings m";

    private VoiceLibrarySql() {}

    static String select(boolean search) {
        return FIELDS
                + " WHERE m.rowid IN (SELECT m.rowid FROM meetings m"
                + (search ? MATCH : "")
                + ORDER
                + " LIMIT ? OFFSET ?)"
                + ORDER;
    }
}
