package dev.pocketllama.voice;

import android.database.Cursor;

import org.json.JSONObject;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;

/** Test-only inspection of every persisted column, including migration and recovery state. */
public final class MeetingRows {
    private MeetingRows() {}

    /** Exercise joined characters across a checkpoint, settings changes and a real database reopen. */
    public static boolean checkTiny(android.content.Context context, VoiceStore original)
            throws Exception {
        String id = original.create("Tiny", false, 0, "zh-Hant", VoiceStore.TINY_ASR);
        try {
            original.part(id, 0, Collections.singletonList(
                    new SpeechRecognizer.Word("謝", 0, 500)), false, 0, 500);
            try (VoiceStore store = new VoiceStore(context)) {
                store.prepareRecognition(id, false, 0, null, false, "en");
                JSONObject state = store.recognitionJob(id);
                if (!"tinyasr".equals(state.getString("asr_engine"))
                        || !"zh-Hant".equals(state.getString("asr_language"))) return false;
                for (String selected : new String[] {VoiceStore.TINY_ASR, VoiceStore.CURRENT_ASR}) {
                    try {
                        store.prepareRecognition(id, false, 0, null, false, "ru", selected);
                        return false;
                    } catch (IOException expected) {
                        if (!store.partDone(id, 0)) return false;
                    }
                }
                store.part(id, 1, Arrays.asList(new SpeechRecognizer.Word("謝", 500, 800, true),
                        new SpeechRecognizer.Word("你", 800, 950, true)), false, 500, 1000);
                store.finishRecognition(id);
            }
            try (Cursor turns = original.turns(id)) {
                if (!turns.moveToFirst() || !"謝謝你".equals(turns.getString(4))) return false;
            }
            original.prepareRecognition(id, false, 0, null, true, "tr", VoiceStore.TINY_ASR);
            if (!"tr".equals(original.recognitionJob(id).getString("asr_language"))
                    || original.hasParts(id)) return false;
            original.prepareRecognition(id, false, 0, null, true, "ru");
            JSONObject current = original.recognitionJob(id);
            return VoiceStore.CURRENT_ASR.equals(current.getString("asr_engine"))
                    && "ru".equals(current.getString("asr_language"));
        } finally {
            original.delete(context, id);
        }
    }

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
