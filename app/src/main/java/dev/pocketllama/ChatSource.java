package dev.pocketllama;

import android.content.Context;
import android.content.Intent;

import org.json.JSONObject;

import java.io.IOException;

/** Resolve a local citation only if its underlying row can still be opened. */
final class ChatSource {
    private ChatSource() {}

    static Intent resolve(Context context, String value) throws Exception {
        JSONObject hit = new JSONObject(value);
        String id = hit.getString("sourceId"), kind = hit.getString("kind");
        if (!id.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"))
            throw new IOException("Invalid source");
        Intent intent;
        if (kind.equals("note")) {
            try (dev.pocketllama.notes.NoteStore notes =
                    new dev.pocketllama.notes.NoteStore(context)) {
                if (notes.get(id).optLong("deleted") != 0)
                    throw new IOException(I18n.t("Заметка не найдена"));
            }
            intent =
                    new Intent(context, dev.pocketllama.notes.NotesActivity.class)
                            .putExtra("note", id);
        } else if (kind.equals("voice")) {
            try (dev.pocketllama.voice.VoiceStore voices =
                    new dev.pocketllama.voice.VoiceStore(context)) {
                voices.currentState(id);
            }
            JSONObject location = hit.optJSONObject("location");
            intent =
                    new Intent(context, dev.pocketllama.voice.VoiceActivity.class)
                            .putExtra("id", id)
                            .putExtra(
                                    "sourceStart",
                                    location == null ? 0 : Math.max(0, location.optLong("start")))
                            .putExtra(
                                    "sourceSummary",
                                    location != null
                                            && location.optString("section").equals("summary"));
        } else if (kind.equals("ocr")) {
            new dev.pocketllama.photo.PhotoStore(context).get(id);
            intent =
                    new Intent(context, dev.pocketllama.photo.PhotoActivity.class)
                            .putExtra("id", id)
                            .putExtra("page", id);
        } else throw new IOException("Invalid source type");

        return intent;
    }
}
