import dev.pocketllama.photo.*;

import org.json.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public class GalleryBench {
    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]);
        android.content.Context context = new android.content.Context(dir);
        DocumentStore docs = new DocumentStore(context, "paddle");
        PhotoStore photos = new PhotoStore(context);
        Path selected = dir.toPath().resolve("selected");
        if (!Files.exists(selected)) {
            String id = "";
            for (int doc = 0; doc < 12; doc++) {
                id = docs.create();
                docs.rename(id, "Conference " + doc);
                for (int page = 0; page < 8; page++) {
                    String p = photos.create(new byte[64], new byte[8], 960, 1280);
                    ArrayList<OcrEngine.Line> lines = new ArrayList<>();
                    for (int i = 0; i < 40; i++)
                        lines.add(
                                new OcrEngine.Line(
                                        "Synthetic 123 EN RU "
                                                + i
                                                + " "
                                                + (doc % 2 == 0 ? "Notes" : "Meeting"),
                                        .95,
                                        new double[] {.1, .015 * i, .7, .015 * i + .01}));
                    photos.progress(p, "done", "", 1, lines, true);
                    docs.add(id, p);
                }
            }
            Files.writeString(selected, id);
        }
        String id = Files.readString(selected);
        for (String q : new String[] {"", "meeting"}) {
            Bench.measure(
                    q.isEmpty() ? "gallery" : "gallery-search",
                    5,
                    13,
                    1,
                    () -> {
                        JSONObject r = docs.list(q, 100);
                        int total = q.isEmpty() ? 12 : 6;
                        if (r.getInt("total") != total || r.optInt("unreadable") != 0)
                            throw new AssertionError("catalog");
                        JSONArray items = r.getJSONArray("items");
                        long done = 0;
                        for (int i = 0; i < items.length(); i++)
                            done += items.getJSONObject(i).getInt("doneCount");
                        if (done != total * 8) throw new AssertionError("missing completions");
                        return done;
                    });
        }
        Bench.measure(
                "gallery-detail", 6, 15, 3, () -> docs.detail(id).getJSONArray("pages").length());
    }
}
