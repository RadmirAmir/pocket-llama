package dev.pocketllama.photo;

import org.json.*;
import org.jsoup.Jsoup;
import org.jsoup.nodes.*;
import org.jsoup.safety.*;
import org.jsoup.select.NodeFilter;

import java.io.IOException;
import java.util.*;

/** Model output is document data; URLs, CSS and executable elements never reach the WebView. */
public final class SafeOcrHtml {
    private SafeOcrHtml() {}

    // Fully configure these once, then only read them while parsing.
    private static final Safelist ALLOWED =
            new Safelist()
                    .addTags(
                            "div", "p", "b", "strong", "i", "em", "u", "del", "s", "sup", "sub",
                            "pre", "code", "span", "ul", "ol", "li", "h1", "h2", "h3", "h4", "h5",
                            "h6", "br", "hr", "table", "thead", "tbody", "tfoot", "tr", "th", "td",
                            "caption", "math", "small", "big", "chem")
                    .addAttributes("td", "rowspan", "colspan")
                    .addAttributes("th", "rowspan", "colspan");
    private static final Set<String> BLOCKS =
            new HashSet<>(
                    Arrays.asList(
                            "p", "div", "li", "tr", "table", "pre", "h1", "h2", "h3", "h4", "h5",
                            "h6"));
    private static final String[] SPANS = {"rowspan", "colspan"};

    static String fencedContent(String value, int firstNewline) {
        int end = value.length();
        if (value.endsWith("```")) end -= 3;
        return value.substring(firstNewline + 1, end).trim();
    }

    // Remove trailing horizontal whitespace per line, then keep at most one
    // blank line. Even large runs in OCR output require only a linear scan.
    private static String normalize(StringBuilder text) {
        int size = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n') {
                while (size > 0 && (text.charAt(size - 1) == ' ' || text.charAt(size - 1) == '\t'))
                    size--;
                if (size >= 2 && text.charAt(size - 2) == '\n' && text.charAt(size - 1) == '\n')
                    continue;
            }
            if (size != i) text.setCharAt(size, c);
            size++;
        }
        return text.substring(0, size).trim();
    }

    /** Only preprocessing. The safelist still applies to every fragment, including plain text. */
    private static final class FragmentFilter implements NodeFilter {
        private final List<Element> inputs = new ArrayList<>();
        boolean hasTables;

        @Override
        public FilterResult head(Node node, int depth) {
            if (!(node instanceof Element)) return FilterResult.CONTINUE;
            Element element = (Element) node;
            switch (element.normalName()) {
                case "script":
                case "style":
                case "iframe":
                case "object":
                case "embed":
                case "svg":
                case "form":
                case "textarea":
                case "button":
                case "link":
                case "meta":
                case "img":
                    return FilterResult.REMOVE;
                case "input":
                    inputs.add(element);
                    break;
                case "table":
                case "th":
                case "td":
                    hasTables = true;
                    break;
            }
            return FilterResult.CONTINUE;
        }

        void apply(Document source) {
            source.filter(this);
            for (Element e : inputs) e.replaceWith(new TextNode(e.hasAttr("checked") ? "☑" : "☐"));
        }
    }

    private static void sanitizeSpans(Document clean) {
        for (Element e : clean.select("[rowspan],[colspan]"))
            for (String attribute : SPANS)
                if (e.hasAttr(attribute)) {
                    try {
                        int n = Integer.parseInt(e.attr(attribute));
                        if (n < 1 || n > 200) throw new NumberFormatException();
                        e.attr(attribute, String.valueOf(n));
                    } catch (NumberFormatException x) {
                        e.removeAttr(attribute);
                    }
                }
    }

    public static JSONObject parse(String raw) throws Exception {
        if (raw == null || raw.length() > 600000)
            throw new IOException("Область содержит слишком много текста");
        for (int i = raw.indexOf('<'), count = 0; i >= 0; i = raw.indexOf('<', i + 1))
            if (++count > 20000) throw new IOException("Слишком сложная разметка области");
        String value = raw.trim();
        if (value.startsWith("```")) {
            int n = value.indexOf('\n');
            if (n >= 0) value = fencedContent(value, n);
        }
        Document source = Jsoup.parseBodyFragment(value);
        FragmentFilter fragments = new FragmentFilter();
        fragments.apply(source);
        Document clean = new Cleaner(ALLOWED).clean(source);
        clean.outputSettings().prettyPrint(false);
        if (fragments.hasTables) sanitizeSpans(clean);
        StringBuilder text = new StringBuilder();
        plain(clean.body(), text);
        String plain = normalize(text);
        if (plain.length() > 250000) throw new IOException("Слишком много текста на странице");
        JSONArray tables = new JSONArray();
        if (fragments.hasTables)
            for (Element table : clean.getElementsByTag("table")) {
                if (table.parents().stream().anyMatch(e -> e.tagName().equals("table"))) continue;
                if (tables.length() >= 40)
                    throw new IOException("Больше 40 таблиц в одной области");
                tables.put(table(table));
            }
        return new JSONObject()
                .put("html", clean.body().html())
                .put("text", plain)
                .put("tables", tables);
    }

    private static void plain(Node node, StringBuilder text) {
        plain(node, text, 0);
    }

    private static void plain(Node node, StringBuilder text, int depth) {
        if (depth > 128) throw new IllegalArgumentException("Слишком глубокая разметка области");
        if (node instanceof TextNode) {
            text.append(((TextNode) node).getWholeText());
            return;
        }
        String tag = node.nodeName();
        if (tag.equals("br") || tag.equals("hr")) text.append('\n');
        for (int i = 0; i < node.childNodeSize(); i++) plain(node.childNode(i), text, depth + 1);
        if (tag.equals("td") || tag.equals("th")) text.append('\t');
        else if (BLOCKS.contains(tag)) text.append('\n');
    }

    private static JSONObject table(Element table) throws Exception {
        String[][] grid = new String[200][];
        JSONArray cells = new JSONArray();
        int rows = 0, cols = 0, allRows = 0;
        for (Element row : table.getElementsByTag("tr")) {
            Element owner = row.closest("table");
            if (owner != table) continue;
            if (rows >= 200) throw new IOException("В таблице больше 200 строк");
            int col = 0;
            if (grid[rows] == null) grid[rows] = new String[200];
            for (Element cell : row.children())
                if (cell.tagName().equals("td") || cell.tagName().equals("th")) {
                    while (col < 200 && grid[rows][col] != null) col++;
                    if (col >= 200 || cells.length() >= 5000)
                        throw new IOException("Слишком большая таблица");
                    int rs = span(cell, "rowspan"), cs = span(cell, "colspan");
                    if (rows + rs > 200 || col + cs > 200)
                        throw new IOException("Слишком большая объединённая ячейка");
                    StringBuilder t = new StringBuilder();
                    plain(cell, t);
                    String content = t.toString().trim();
                    allRows = Math.max(allRows, rows + rs);
                    for (int y = rows; y < rows + rs; y++) {
                        if (grid[y] == null) grid[y] = new String[200];
                        for (int x = col; x < col + cs; x++) {
                            if (grid[y][x] != null)
                                throw new IOException("Пересекающиеся ячейки таблицы");
                            grid[y][x] = "";
                        }
                    }
                    grid[rows][col] = content;
                    cells.put(
                            new JSONObject()
                                    .put("row", rows)
                                    .put("col", col)
                                    .put("rowspan", rs)
                                    .put("colspan", cs)
                                    .put("header", cell.tagName().equals("th"))
                                    .put("text", content));
                    col += cs;
                    cols = Math.max(cols, col);
                }
            rows++;
        }
        allRows = Math.max(allRows, rows);
        JSONArray data = new JSONArray();
        for (int y = 0; y < allRows; y++) {
            JSONArray a = new JSONArray();
            for (int x = 0; x < cols; x++) a.put(grid[y][x] == null ? "" : grid[y][x]);
            data.put(a);
        }
        return new JSONObject()
                .put("rows", data)
                .put("cells", cells)
                .put("rowCount", allRows)
                .put("colCount", cols)
                .put("html", table.outerHtml());
    }

    private static int span(Element cell, String name) {
        // sanitizeSpans has already removed malformed spans. Most cells have neither attribute.
        String value = cell.attr(name);
        return value.isEmpty() ? 1 : Integer.parseInt(value);
    }
}
