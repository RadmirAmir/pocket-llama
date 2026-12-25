package dev.pocketllama.voice;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;

/** Exercise the production serializer on the existing encrypted Android migration fixtures. */
public final class VoiceExportRegression {
    private VoiceExportRegression() {}

    private static String read(Context c, VoiceStore store, String id, String format)
            throws Exception {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        VoiceExport.write(c, store, id, format, data);
        return data.toString("UTF-8");
    }

    public static void check(Context c, VoiceStore store, String id) throws Exception {
        JSONObject selected = store.exportMetadata(id, "srt");
        if (selected.length() != 1 || !id.equals(selected.getString("id")))
            throw new AssertionError("SRT must not load summary or source fields");
        String title = "Старая запись · тест",
                summary = "Сохранённый конспект",
                spoken = "Не потерять эту реплику";
        String md = read(c, store, id, "md");
        if (!md.startsWith("# " + title + "\n\n" + summary + "\n\n## Расшифровка\n\n")
                || !md.contains(spoken)
                || md.contains("аудиодорожке"))
            throw new AssertionError("Markdown recording metadata and original text");
        String srt = read(c, store, id, "srt");
        if (!srt.startsWith("1\n00:00:00,000 --> 00:00:01,000\n")
                || !srt.contains(spoken)
                || srt.contains(summary))
            throw new AssertionError("Subtitle index, time and speech");
        JSONObject exported = new JSONObject(read(c, store, id, "json"));
        if (!title.equals(exported.getString("title"))
                || !summary.equals(exported.getString("summary"))
                || exported.getLong("duration_ms") != 2000
                || !"recording".equals(exported.getString("summary_basis"))
                || !spoken.equals(
                        exported.getJSONArray("turns").getJSONObject(0).getString("text")))
            throw new AssertionError("JSON recording metadata and original text");
        if (!VoiceExport.transcript(store, id).contains(spoken))
            throw new AssertionError("Clipboard transcript");
        System.out.println("PASS migrated Markdown, JSON, SRT and clipboard text");
    }

    public static void video(Context c, VoiceStore store, String id, String url) throws Exception {
        String md = read(c, store, id, "md");
        JSONObject json = new JSONObject(read(c, store, id, "json"));
        if (!md.contains("Источник: " + url)
                || !md.contains("Конспект составлен по аудиодорожке.")
                || !url.equals(json.getString("source_url"))
                || !"audio_track_only".equals(json.getString("summary_basis")))
            throw new AssertionError("Video audio-only provenance");
        System.out.println("PASS video provenance in Markdown and JSON");
    }
}
