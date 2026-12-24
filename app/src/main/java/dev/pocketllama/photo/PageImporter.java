package dev.pocketllama.photo;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.IOException;
import java.util.List;
import java.util.function.IntConsumer;

/** Owns one picker result. Completed pages are durable if a later page fails. */
final class PageImporter {
    private final Context context;
    private final PhotoStore photos;
    private final DocumentStore docs;
    private final String document;
    private final IntConsumer progress;
    private int pages;

    PageImporter(
            Context context,
            PhotoStore photos,
            DocumentStore docs,
            String document,
            IntConsumer progress) {
        this.context = context;
        this.photos = photos;
        this.docs = docs;
        this.document = document;
        this.progress = progress;
    }

    void add(List<Uri> uris) throws Exception {
        pages = docs.get(document).getJSONArray("pages").length();
        for (Uri uri : uris) {
            if (pages >= DocumentStore.MAX_PAGES)
                throw new IOException(
                        "Добавлены первые 50 страниц. Остальные можно импортировать в новый"
                            + " документ");
            if ("application/pdf".equals(context.getContentResolver().getType(uri))) addPdf(uri);
            else append(PhotoImages.importUri(context, photos, uri));
        }
    }

    private void append(String page) throws Exception {
        docs.add(document, page);
        progress.accept(++pages);
    }

    private void addPdf(Uri uri) throws Exception {
        try (ParcelFileDescriptor fd = context.getContentResolver().openFileDescriptor(uri, "r")) {
            if (fd == null) throw new IOException("PDF недоступен");
            if (fd.getStatSize() > 128L * 1024 * 1024)
                throw new IOException("PDF больше 128 МБ. Разделите его на несколько документов");
            try (PdfRenderer pdf = new PdfRenderer(fd)) {
                for (int i = 0; i < pdf.getPageCount(); i++) {
                    if (pages >= DocumentStore.MAX_PAGES)
                        throw new IOException(
                                "Добавлены первые 50 страниц. Разделите PDF на несколько"
                                    + " документов");
                    try (PdfRenderer.Page page = pdf.openPage(i)) {
                        append(render(page));
                    }
                }
            }
        }
    }

    private String render(PdfRenderer.Page page) throws Exception {
        int w = page.getWidth(), h = page.getHeight();
        double scale =
                Math.min(
                        3,
                        Math.min(4096. / Math.max(w, h), Math.sqrt(10000000. / ((double) w * h))));
        Bitmap bitmap =
                Bitmap.createBitmap(
                        Math.max(1, (int) Math.round(w * scale)),
                        Math.max(1, (int) Math.round(h * scale)),
                        Bitmap.Config.ARGB_8888);
        try {
            bitmap.eraseColor(Color.WHITE);
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
            // The page was composited on opaque white. There is no alpha plane to flatten.
            bitmap.setHasAlpha(false);
            return PhotoImages.saveBitmap(photos, bitmap);
        } finally {
            bitmap.recycle();
        }
    }
}
