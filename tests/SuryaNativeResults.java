import dev.pocketllama.photo.SafeOcrHtml;
import dev.pocketllama.photo.SuryaPageHtml;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.file.Files;
import java.nio.file.Path;

/** Use production parsers for both a page response and the earlier layout / cropped blocks path. */
public final class SuryaNativeResults {
    private static final String[] INVOICE = {
        "Счёт", "Invoice", "Бумага", "500", "100", "600", "Итого"
    };
    private static final String[] PLAN = {"25 октября 2026", "Иван Петров", "904172", "15 дней"};

    private static void verify(String label, JSONArray blocks, boolean invoice) throws Exception {
        StringBuilder text = new StringBuilder();
        boolean table = false;
        for (int j = 0; j < blocks.length(); j++) {
            JSONObject block = blocks.getJSONObject(j);
            text.append(block.getString("text")).append('\n');
            if (!block.optBoolean("complete", true))
                throw new AssertionError("unfinished native block");
            JSONArray tables = block.getJSONArray("tables");
            for (int i = 0; i < tables.length(); i++) {
                JSONObject t = tables.getJSONObject(i);
                if (t.getInt("rowCount") != 4 || t.getInt("colCount") != 3)
                    throw new AssertionError("native table shape");
                table = true;
            }
        }
        for (String value : invoice ? INVOICE : PLAN)
            if (text.indexOf(value) < 0) throw new AssertionError(label + " missing " + value);
        if (invoice && !table) throw new AssertionError("No table block");
    }

    public static void main(String[] args) throws Exception {
        JSONArray results = new JSONArray(Files.readString(Path.of(args[0])));
        JSONArray crops = new JSONArray();
        int pages = 0;
        boolean invoice = false, plan = false, legacy = false;
        for (int i = 0; i < results.length(); i++) {
            JSONObject r = results.getJSONObject(i);
            String label = r.getString("label");
            String raw =
                    r.getJSONObject("response")
                            .getJSONArray("choices")
                            .getJSONObject(0)
                            .getJSONObject("message")
                            .getString("content");
            if (label.startsWith("legacy-block-")) crops.put(SafeOcrHtml.parse(raw));
            if (label.equals("legacy-layout")) legacy = true;
            if (!label.endsWith("invoice") && !label.endsWith("text")) continue;
            JSONArray blocks =
                    SuryaPageHtml.parse(raw, r.getInt("width"), r.getInt("height"), true);
            verify(label, blocks, label.endsWith("invoice"));
            invoice |= label.equals("f16-invoice");
            plan |= label.equals("f16-text");
            pages++;
        }
        if (!invoice || !plan) throw new AssertionError("Missing real full-page results");
        if (legacy || crops.length() > 0) verify("legacy invoice", crops, true);
        System.out.println(
                "Production HTML parser: "
                        + pages
                        + " pages and "
                        + crops.length()
                        + " crops passed");
    }
}
