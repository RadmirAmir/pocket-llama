package dev.pocketllama.voice;

import android.database.Cursor;

import org.json.JSONObject;

/** Test-only inspection of every persisted column, including migration and recovery state. */
public final class MeetingRows {
    private MeetingRows() {}

    public static boolean checkProjections(VoiceStore store, String id) throws Exception {
        JSONObject row = read(store, id);
        boolean video = !row.getString("video_url").isEmpty();
        return store.isVideo(id) == video
                && store.videoForSummary(id) == video
                && store.videoUrl(id).equals(row.getString("video_url"))
                && store.summary(id).equals(row.getString("summary"))
                && store.summaryForIndex(id).getString("summary").equals(store.summary(id))
                && store.title(id).equals(row.getString("title"))
                && store.transcribed(id) == (row.getInt("asr_done") != 0);
    }

    public static JSONObject read(VoiceStore store, String id) throws Exception {
        try (Cursor cursor =
                store.getReadableDatabase()
                        .rawQuery("SELECT * FROM meetings WHERE id=?", new String[] {id})) {
            if (!cursor.moveToFirst()) throw new AssertionError("Missing meeting");
            return VoiceStore.row(cursor);
        }
    }
}
