import android.content.Context;

import dev.pocketllama.photo.*;

import org.json.*;

import java.util.*;

/**
 * A real Android JsonReader, file locks and authenticated page files under a disposable test key.
 */
public final class AndroidGalleryRegression {
    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
    }

    public static void run(Context c) throws Exception {
        PhotoStore store = new PhotoStore(c);
        DocumentStore docs = new DocumentStore(c, "paddle");
        String page = store.create(new byte[] {1, 2}, new byte[] {3}, 2000, 1000);
        String legacy = store.create(new byte[] {4, 5}, new byte[] {6}, 900, 1200);
        store.edit(legacy, "Old archive");
        String id = docs.create();
        docs.add(id, page);
        docs.rename(id, "Отчёт");
        store.scan(page, new JSONArray("[0.1,0.1,0.95,0.05,0.9,0.95,0.12,0.9]"), "gray");
        store.rotate(page);
        JSONArray blocks = new JSONArray();
        for (int i = 0; i < 80; i++)
            blocks.put(
                    new JSONObject()
                            .put("complete", true)
                            .put("text", "Проверка абзаца " + i + " · Large OCR page [" + i + "]")
                            .put("box", new JSONArray("[0,0,0.5,0,0.5,0.9,0,0.9]"))
                            .put(
                                    "tables",
                                    new JSONArray()
                                            .put(
                                                    new JSONObject()
                                                            .put(
                                                                    "rows",
                                                                    new JSONArray(
                                                                            "[[1,2],[3,4]]")))));
        store.analysis(page, "done", "", 1, new JSONObject().put("blocks", blocks));
        JSONObject full = store.get(page);
        JSONObject row = docs.detail(id).getJSONArray("pages").getJSONObject(0);
        for (String field :
                new String[] {
                    "id",
                    "created",
                    "updated",
                    "engine",
                    "width",
                    "height",
                    "rotation",
                    "state",
                    "edited",
                    "scan"
                })
            check(
                    String.valueOf(row.get(field)).equals(String.valueOf(full.get(field))),
                    "projection mismatch for " + field);
        for (String field : new String[] {"text", "lines", "analysis"})
            check(!row.has(field), "unrequested body " + field);
        JSONObject item = docs.list("АБЗАЦА 79", 50).getJSONArray("items").getJSONObject(0);
        check(
                item.getInt("doneCount") == 1 && item.getString("cover").equals(page),
                "text match in nested OCR body");
        check(
                docs.list("archive", 50)
                        .getJSONArray("items")
                        .getJSONObject(0)
                        .getBoolean("legacy"),
                "legacy search");
        check(docs.list("отчёт", 50).getInt("total") == 1, "title search");
        check(docs.list("", 1).getBoolean("more"), "pagination");
        store.edit(page, "Corrected text");
        store.resetRecognition(page);
        store.beginInService(page, false);
        store.progress(page, "processing", "", 0, Collections.emptyList(), true);
        store.progress(page, "interrupted", "", 0, Collections.emptyList(), false);
        check(
                new PhotoStore(c).get(page).getString("text").equals("Corrected text"),
                "provisional pass preserves corrections");
        check(
                Arrays.equals(store.image(page, true), new byte[] {3}),
                "image service authenticates preview");
        docs.delete(id);
        store.delete(legacy);
        System.out.println(
                "PASS: Android gallery projections, nested OCR, legacy pages, transforms, search"
                    + " and restart protection");
    }
}
