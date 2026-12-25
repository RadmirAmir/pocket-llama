package dev.pocketllama.photo;

import android.content.Context;
import android.graphics.Bitmap;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;

public final class ScanExports {
    private final PhotoStore photos;
    private final JSONObject document;
    private final JSONArray pages;

    private ScanExports(Context context, String id) throws Exception {
        document = new DocumentStore(context).get(id);
        pages = document.getJSONArray("pages");
        if (pages.length() == 0) throw new IOException("Добавьте страницы документа");
        photos = new PhotoStore(context);
    }

    public static void write(Context context, String id, String format, OutputStream out)
            throws Exception {
        ScanExports export = new ScanExports(context, id);
        switch (format) {
            case "pdf":
                export.pdf(context, out);
                break;
            case "xlsx":
                ScanXlsx.stream(out, export::tables);
                break;
            case "json":
                export.json(new OutputStreamWriter(out, StandardCharsets.UTF_8));
                break;
            case "md":
            case "txt":
                export.text(
                        new OutputStreamWriter(out, StandardCharsets.UTF_8), format.equals("md"));
                break;
            default:
                throw new IOException("Неизвестный формат экспорта");
        }
    }

    private JSONObject read(int index) throws Exception {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        return photos.get(pages.getString(index));
    }

    private void pdf(Context context, OutputStream out) throws Exception {
        byte[] font;
        try (InputStream in = context.getAssets().open("fonts/Manrope.ttf")) {
            font = dev.pocketllama.core.TextAttachment.readLimited(in, 4 * 1024 * 1024);
        }
        new ScanPdf(out, font)
                .write(
                        new ScanPdf.Source() {
                            public int count() {
                                return pages.length();
                            }

                            public ScanPdf.Page page(int index) throws Exception {
                                return pdfPage(index);
                            }
                        });
    }

    private ScanPdf.Page pdfPage(int index) throws Exception {
        JSONObject meta = read(index);
        ScanPdf.Page page = new ScanPdf.Page();
        Bitmap bitmap = ScanImages.render(photos.image(pages.getString(index), false), meta, 2400);
        try {
            page.jpeg = ScanImages.jpeg(bitmap, 92);
            page.width = bitmap.getWidth();
            page.height = bitmap.getHeight();
        } finally {
            bitmap.recycle();
        }
        int[] size = ScanImages.dimensions(meta);
        page.coordinateWidth = size[0];
        page.coordinateHeight = size[1];
        if (meta.optBoolean("edited")) {
            JSONArray box =
                    new JSONArray(new int[] {0, 0, size[0], 0, size[0], size[1], 0, size[1]});
            JSONObject line = new JSONObject().put("text", meta.optString("text")).put("box", box);
            page.lines = new JSONArray().put(line);
        } else page.lines = meta.optJSONArray("lines");
        return page;
    }

    private static JSONArray blocks(JSONObject page) {
        JSONObject analysis = page.optJSONObject("analysis");
        return analysis == null ? null : analysis.optJSONArray("blocks");
    }

    private void tables(ScanXlsx.Sheet sink) throws Exception {
        for (int i = 0; i < pages.length(); i++) {
            JSONArray blocks = blocks(read(i));
            if (blocks == null) continue;
            for (int j = 0; j < blocks.length(); j++) {
                JSONArray tables = blocks.getJSONObject(j).optJSONArray("tables");
                if (tables == null) continue;
                for (int k = 0; k < tables.length(); k++) sink.add(tables.getJSONObject(k));
            }
        }
    }

    private void json(Writer writer) throws Exception {
        writer.write("{\"format\":\"pocket-scan-v1\",\"document\":");
        writer.write(document.toString());
        writer.write(",\"pages\":[");
        for (int i = 0; i < pages.length(); i++) {
            if (i > 0) writer.write(',');
            writer.write(read(i).toString());
        }
        writer.write("]}");
        writer.flush();
    }

    private void text(Writer writer, boolean markdown) throws Exception {
        writer.write((markdown ? "# " : "") + document.optString("title") + "\n\n");
        for (int i = 0; i < pages.length(); i++) {
            JSONObject page = read(i);
            writer.write((markdown ? "## " : "") + "Страница " + (i + 1) + "\n\n");
            JSONArray blocks = markdown && !page.optBoolean("edited") ? blocks(page) : null;
            boolean written = false;
            if (blocks != null) {
                for (int j = 0; j < blocks.length(); j++) {
                    JSONObject block = blocks.getJSONObject(j);
                    if (block.optBoolean("complete") && !block.optString("html").isEmpty()) {
                        writer.write(block.getString("html"));
                        writer.write("\n\n");
                        written = true;
                    }
                }
            }
            if (!written) {
                writer.write(page.optString("text"));
                writer.write("\n\n");
            }
        }
        writer.flush();
    }
}
