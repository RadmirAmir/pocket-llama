package dev.pocketllama.photo;

import android.util.JsonReader;
import android.util.JsonToken;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Read-only view of an authenticated record for the gallery, page strip and previews. Full OCR
 * trees can be much larger than the values needed here. Never write this projection back to disk.
 * Only a text search needs the recognized body.
 */
final class PageMetadata {
    private PageMetadata() {}

    static JSONObject read(byte[] record, boolean includeText) throws Exception {
        JSONObject page = new JSONObject();
        try (JsonReader input =
                new JsonReader(
                        new InputStreamReader(
                                new ByteArrayInputStream(record), StandardCharsets.UTF_8))) {
            input.beginObject();
            while (input.hasNext()) {
                String field = input.nextName();
                if (input.peek() == JsonToken.NULL) {
                    input.nextNull();
                    continue;
                }
                switch (field) {
                    case "id":
                    case "title":
                    case "state":
                    case "detail":
                    case "engine":
                        page.put(field, input.nextString());
                        break;
                    case "created":
                    case "updated":
                    case "bytes":
                        page.put(field, input.nextLong());
                        break;
                    case "width":
                    case "height":
                    case "rotation":
                        page.put(field, input.nextInt());
                        break;
                    case "progress":
                        page.put(field, input.nextDouble());
                        break;
                    case "edited":
                        page.put(field, input.nextBoolean());
                        break;
                    case "scan":
                        page.put(field, scan(input));
                        break;
                    case "text":
                        if (includeText) page.put(field, input.nextString());
                        else input.skipValue();
                        break;
                    default:
                        input.skipValue();
                }
            }
            input.endObject();
            if (input.peek() != JsonToken.END_DOCUMENT) throw new IOException("Фото не найдено");
        }
        return page;
    }

    private static JSONObject scan(JsonReader input) throws Exception {
        JSONObject recipe = new JSONObject();
        input.beginObject();
        while (input.hasNext()) {
            String name = input.nextName();
            if ("corners".equals(name)) {
                JSONArray points = new JSONArray();
                input.beginArray();
                while (input.hasNext()) {
                    if (points.length() >= 8)
                        throw new IOException("Укажите четыре угла документа");
                    points.put(input.nextDouble());
                }
                input.endArray();
                recipe.put(name, points);
            } else if ("filter".equals(name)) recipe.put(name, input.nextString());
            else input.skipValue();
        }
        input.endObject();
        return recipe;
    }
}
