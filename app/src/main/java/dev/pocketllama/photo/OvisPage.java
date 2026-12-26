package dev.pocketllama.photo;

import org.json.*;
import org.jsoup.nodes.Entities;

import java.io.IOException;
import java.util.HashSet;

/** Convert OvisOCR3 document_structured output to the scanner's encrypted block format. */
final class OvisPage {
    private OvisPage() {}

    private static String label(String category) throws IOException {
        switch (category) {
            case "image":
            case "header_image":
            case "footer_image":
                return "Image";
            case "chart":
                return "Figure";
            case "table":
                return "Table";
            case "display_formula":
            case "inline_formula":
                return "Equation-Block";
            case "doc_title":
            case "paragraph_title":
                return "Section-Header";
            case "figure_title":
                return "Caption";
            case "footer":
                return "Page-Footer";
            case "header":
                return "Page-Header";
            case "footnote":
            case "vision_footnote":
                return "Footnote";
            case "reference_content":
                return "Bibliography";
            case "algorithm":
                return "Code-Block";
            case "abstract":
            case "aside_text":
            case "content":
            case "text":
            case "number":
            case "formula_number":
            case "seal":
            case "vertical_text":
                return "Text";
            default:
                throw invalid();
        }
    }

    private static IOException invalid() {
        return new IOException(
                "OvisOCR3 не удалось прочитать разметку. Повторите или выберите OpenOCRv2.");
    }

    // Expected shape is a list of flat records with one short coordinate array.
    private static void checkDepth(String raw) throws IOException {
        int depth = 0;
        boolean quoted = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (quoted && c == '\\') i++;
            else if (c == '"') quoted = !quoted;
            else if (!quoted) {
                if (c == '[' || c == '{') depth++;
                if (c == ']' || c == '}') depth--;
                if (depth < 0 || depth > 3 || c == '\'' || c == '/') throw invalid();
            }
        }
        if (quoted || depth != 0) throw invalid();
    }

    static JSONArray parse(String raw, int width, int height) throws Exception {
        if (raw == null || raw.length() > 512000 || width <= 0 || height <= 0) throw invalid();
        String text = raw.trim();
        if (text.startsWith("```") && text.endsWith("```") && text.indexOf('\n') > 0)
            text = SafeOcrHtml.fencedContent(text, text.indexOf('\n'));
        checkDepth(text);
        try {
            JSONTokener input = new JSONTokener(text);
            Object value = input.nextValue();
            if (!(value instanceof JSONArray) || input.nextClean() != 0) throw invalid();
            JSONArray regions = (JSONArray) value, blocks = new JSONArray();
            if (regions.length() > 200) throw invalid();
            HashSet<String> seen = new HashSet<>();
            for (int i = 0; i < regions.length(); i++) {
                JSONObject region = regions.getJSONObject(i);
                if (!(region.get("content") instanceof String)) throw invalid();
                String label = label(region.getString("category"));
                JSONArray box = region.getJSONArray("bbox");
                if (box.length() != 4) throw invalid();
                for (int j = 0; j < 4; j++) {
                    Object n = box.get(j);
                    if (!(n instanceof Number)
                            || ((Number) n).doubleValue() != box.getInt(j)
                            || box.getInt(j) < 0
                            || box.getInt(j) > 1000) throw invalid();
                }
                if (box.getInt(0) >= box.getInt(2)
                        || box.getInt(1) >= box.getInt(3)
                        || !seen.add(label + box)) throw invalid();
                JSONObject block;
                try {
                    block = SuryaProtocol.region(i, label, box, 0, width, height);
                } catch (IOException malformed) {
                    throw invalid();
                }
                // No generated images, URLs or HTML outside sanitized tables are rendered.
                String content =
                        SuryaProtocol.visual(label) ? "" : region.getString("content").trim();
                if (label.equals("Table")) {
                    JSONObject parsed = SafeOcrHtml.parse(content);
                    if (parsed.getJSONArray("tables").length() == 0) throw invalid();
                    block.put("html", parsed.getString("html"))
                            .put("text", parsed.getString("text"))
                            .put("tables", parsed.getJSONArray("tables"));
                } else {
                    block.put("html", Entities.escape(content))
                            .put("text", content)
                            .put("tables", new JSONArray());
                }
                blocks.put(block.put("complete", true).put("confidence", -1));
            }
            return blocks;
        } catch (JSONException malformed) {
            throw invalid();
        }
    }
}
