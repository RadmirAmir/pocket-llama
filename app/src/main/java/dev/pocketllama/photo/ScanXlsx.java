package dev.pocketllama.photo;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

/** OOXML inline strings: recognized values cannot become executable spreadsheet formulas. */
public final class ScanXlsx {
    private ScanXlsx() {}

    private static final String LIMIT = "Экспортируйте не больше 200 таблиц за раз";
    private static final String EMPTY = "Нет распознанных таблиц. Запустите Surya для документа";

    interface Tables {
        void forEach(Sheet consumer) throws Exception;
    }

    interface Sheet {
        void add(JSONObject table) throws Exception;
    }

    public static void write(OutputStream out, List<JSONObject> tables) throws Exception {
        if (tables.isEmpty()) throw new IOException(EMPTY);
        if (tables.size() > 200) throw new IOException(LIMIT);
        stream(
                out,
                sink -> {
                    for (JSONObject table : tables) sink.add(table);
                });
    }

    /** Only one worksheet's cells and merging ranges are needed at a time. */
    static void stream(OutputStream out, Tables tables) throws Exception {
        try (ZipOutputStream z = new ZipOutputStream(out)) {
            Workbook workbook = new Workbook(z);
            tables.forEach(workbook::add);
            workbook.finish();
        }
    }

    private static final class Workbook {
        private final ZipOutputStream z;
        private int count;
        private final StringBuilder types =
                new StringBuilder(
                        "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Types"
                            + " xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default"
                            + " Extension=\"rels\""
                            + " ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default"
                            + " Extension=\"xml\" ContentType=\"application/xml\"/><Override"
                            + " PartName=\"/xl/workbook.xml\""
                            + " ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>");
        private final StringBuilder
                book =
                        new StringBuilder(
                                "<workbook"
                                    + " xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\""
                                    + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>"),
                rels =
                        new StringBuilder(
                                "<Relationships"
                                    + " xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");

        Workbook(ZipOutputStream z) {
            this.z = z;
        }

        void add(JSONObject table) throws Exception {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            if (count >= 200) throw new IOException(LIMIT);
            int number = ++count;
            z.putNextEntry(new ZipEntry("xl/worksheets/sheet" + number + ".xml"));
            Writer writer = new BufferedWriter(new OutputStreamWriter(z, StandardCharsets.UTF_8));
            sheet(writer, table.getJSONArray("cells"));
            writer.flush();
            z.closeEntry();
            types.append("<Override PartName=\"/xl/worksheets/sheet")
                    .append(number)
                    .append(
                            ".xml\""
                                + " ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
            book.append("<sheet name=\"Таблица ")
                    .append(number)
                    .append("\" sheetId=\"")
                    .append(number)
                    .append("\" r:id=\"rId")
                    .append(number)
                    .append("\"/>");
            rels.append("<Relationship Id=\"rId")
                    .append(number)
                    .append(
                            "\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\""
                                + " Target=\"worksheets/sheet")
                    .append(number)
                    .append(".xml\"/>");
        }

        void finish() throws IOException {
            if (count == 0) throw new IOException(EMPTY);
            entry(z, "[Content_Types].xml", types.append("</Types>").toString());
            entry(
                    z,
                    "_rels/.rels",
                    "<Relationships"
                        + " xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship"
                        + " Id=\"rId1\""
                        + " Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\""
                        + " Target=\"xl/workbook.xml\"/></Relationships>");
            entry(
                    z,
                    "xl/workbook.xml",
                    book.append("</sheets><calcPr calcMode=\"manual\"/></workbook>").toString());
            entry(z, "xl/_rels/workbook.xml.rels", rels.append("</Relationships>").toString());
        }
    }

    private static void sheet(Writer out, JSONArray cells) throws Exception {
        List<JSONObject> ordered = new ArrayList<>(cells.length());
        for (int i = 0; i < cells.length(); i++) ordered.add(cells.getJSONObject(i));
        ordered.sort(
                Comparator.comparingInt((JSONObject cell) -> cell.optInt("row"))
                        .thenComparingInt(cell -> cell.optInt("col")));
        StringBuilder merges = new StringBuilder();
        int merged = 0, current = -1, previous = -1;
        out.write(
                "<worksheet"
                    + " xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
        for (JSONObject c : ordered) {
            int row = c.getInt("row"), col = c.getInt("col");
            int rs = c.optInt("rowspan", 1), cs = c.optInt("colspan", 1);
            if (row < 0 || col < 0 || rs < 1 || cs < 1 || row > 200 - rs || col > 200 - cs)
                throw new IOException("Слишком большая таблица");
            if (current != row) {
                if (current != -1) out.write("</row>");
                out.write("<row r=\"" + (row + 1) + "\">");
                current = row;
                previous = -1;
            }
            if (col <= previous) throw new IOException("Пересекающиеся ячейки таблицы");
            previous = col;
            String value = c.optString("text");
            if (value.length() > 32767)
                throw new IOException("В ячейке больше 32767 символов. Выберите JSON");
            String ref = COLUMNS[col] + (row + 1);
            out.write("<c r=\"" + ref + "\" t=\"inlineStr\"><is><t xml:space=\"preserve\">");
            xml(out, value);
            out.write("</t></is></c>");
            if (rs > 1 || cs > 1) {
                merged++;
                merges.append("<mergeCell ref=\"")
                        .append(ref)
                        .append(':')
                        .append(COLUMNS[col + cs - 1])
                        .append(row + rs)
                        .append("\"/>");
            }
        }
        if (current != -1) out.write("</row>");
        out.write("</sheetData>");
        if (merged > 0) {
            out.write("<mergeCells count=\"" + merged + "\">");
            out.write(merges.toString());
            out.write("</mergeCells>");
        }
        out.write("</worksheet>");
    }

    private static void xml(Writer out, String value) throws IOException {
        int start = 0;
        for (int i = 0; i < value.length(); ) {
            int c = value.codePointAt(i), end = i + Character.charCount(c);
            String escaped;
            switch (c) {
                case '&':
                    escaped = "&amp;";
                    break;
                case '<':
                    escaped = "&lt;";
                    break;
                case '>':
                    escaped = "&gt;";
                    break;
                case '"':
                    escaped = "&quot;";
                    break;
                case '\'':
                    escaped = "&apos;";
                    break;
                default:
                    if (c == 9
                            || c == 10
                            || c == 13
                            || c >= 32 && c <= 0xD7FF
                            || c >= 0xE000 && c <= 0xFFFD
                            || c >= 0x10000) {
                        i = end;
                        continue;
                    }
                    escaped = "";
            }
            out.write(value, start, i - start);
            out.write(escaped);
            start = end;
            i = end;
        }
        out.write(value, start, value.length() - start);
    }

    public static String xml(String value) {
        StringWriter out = new StringWriter();
        try {
            xml(out, value);
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
        return out.toString();
    }

    private static final String[] COLUMNS = new String[200];

    static {
        for (int n = 0; n < COLUMNS.length; n++) COLUMNS[n] = column(n);
    }

    private static String column(int n) {
        StringBuilder s = new StringBuilder();
        for (n++; n > 0; n = (n - 1) / 26) s.insert(0, (char) ('A' + (n - 1) % 26));
        return s.toString();
    }

    private static void entry(ZipOutputStream z, String name, String text) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(text.getBytes(StandardCharsets.UTF_8));
        z.closeEntry();
    }
}
