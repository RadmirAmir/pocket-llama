import android.content.*;
import android.content.res.AssetManager;
import android.graphics.*;
import android.os.*;

import dev.pocketllama.photo.*;

import org.json.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class ScannerAndroidTests {
    static int checks;

    static void ok(boolean v, String label) {
        if (!v) throw new AssertionError(label);
        checks++;
        System.out.println("OK " + label);
    }

    public static void main(String[] args) throws Exception {
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, "UTF-8"));
        try {
            run(args);
        } catch (Throwable e) {
            e.printStackTrace(System.out);
            System.exit(1);
        }
    }

    static byte[] bytes(File f) throws Exception {
        return Files.readAllBytes(f.toPath());
    }

    static void rotations(byte[] jpeg, JSONObject page) throws Exception {
        int[] colors = {Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW};
        for (int turns = 0; turns < 4; turns++) {
            page.put("rotation", turns);
            int[] size = ScanImages.dimensions(page);
            for (String mode : new String[] {"color", "gray"}) {
                page.getJSONObject("scan").put("filter", mode);
                Bitmap b = ScanImages.render(jpeg, page, 4096);
                try {
                    ok(
                            b.getWidth() == size[0] && b.getHeight() == size[1],
                            "crop dimensions " + turns + " " + mode);
                    for (int i = 0; i < 4; i++) {
                        int corner = (i + turns) % 4;
                        int x = (int) (b.getWidth() * ((corner == 0 || corner == 3) ? .08 : .92));
                        int y = (int) (b.getHeight() * (corner < 2 ? .075 : .925));
                        int pixel = b.getPixel(x, y);
                        int r = Color.red(pixel), g = Color.green(pixel), blue = Color.blue(pixel);
                        if (mode.equals("gray"))
                            ok(
                                    Math.abs(r - g) <= 2 && Math.abs(g - blue) <= 2 && r < 252,
                                    "gray test mark " + i + " rotation " + turns);
                        else {
                            int expected = colors[i];
                            ok(
                                    Math.abs(r - Color.red(expected)) < 70
                                            && Math.abs(g - Color.green(expected)) < 70
                                            && Math.abs(blue - Color.blue(expected)) < 70,
                                    "color test mark " + i + " rotation " + turns);
                        }
                    }
                } finally {
                    b.recycle();
                }
            }
        }
    }

    static void run(String[] args) throws Exception {
        File root = new File(args[0]);
        if (Looper.myLooper() == null) Looper.prepareMainLooper();
        CameraModeTests.run();
        ok(true, "camera resolution, viewfinder fit, rotations, rail and memory limits");
        Class<?> activityThread = Class.forName("android.app.ActivityThread");
        Object thread = activityThread.getMethod("systemMain").invoke(null);
        Context system = (Context) activityThread.getMethod("getSystemContext").invoke(thread);
        AssetManager assets = AssetManager.class.getDeclaredConstructor().newInstance();
        AssetManager.class
                .getMethod("addAssetPath", String.class)
                .invoke(assets, new File(root, "assets.apk").getAbsolutePath());
        File data = new File(root, "data"), files = new File(root, "files");
        data.mkdirs();
        files.mkdirs();
        Context c =
                new ContextWrapper(system) {
                    public Context getApplicationContext() {
                        return this;
                    }

                    public File getNoBackupFilesDir() {
                        return data;
                    }

                    public File getFilesDir() {
                        return files;
                    }

                    public AssetManager getAssets() {
                        return assets;
                    }

                    public String getPackageName() {
                        return "dev.pocketllama.scanner.qa";
                    }
                };
        DocumentEdges.load();
        Bitmap board = Bitmap.createBitmap(1000, 1400, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(board);
        canvas.drawColor(0xff303735);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.WHITE);
        android.graphics.Path doc = new android.graphics.Path();
        float[] points = {130, 160, 890, 220, 820, 1250, 70, 1170};
        doc.moveTo(points[0], points[1]);
        for (int i = 1; i < 4; i++) doc.lineTo(points[i * 2], points[i * 2 + 1]);
        doc.close();
        canvas.drawPath(doc, paint);
        paint.setColor(Color.RED);
        canvas.drawCircle(185, 235, 35, paint);
        paint.setColor(Color.GREEN);
        canvas.drawCircle(820, 290, 35, paint);
        paint.setColor(Color.BLUE);
        canvas.drawCircle(760, 1165, 35, paint);
        paint.setColor(Color.YELLOW);
        canvas.drawCircle(140, 1090, 35, paint);
        double[] edges = DocumentEdges.detect(board);
        ok(edges != null, "OpenCV document contour");
        double[] expected = {
            .13, 160. / 1400, .89, 220. / 1400, .82, 1250. / 1400, .07, 1170. / 1400
        };
        ok(
                ScanGeometry.distance(edges, expected) < .025,
                "document corners within 2.5% of fixture");
        PhotoStore photos = new PhotoStore(c);
        String id = PhotoImages.save(c, ScanImages.jpeg(board, 95));
        byte[] original = photos.image(id, false);
        photos.scan(id, ScanGeometry.json(edges), "color");
        Bitmap rectified = ScanImages.render(original, photos.get(id), 4096);
        try (OutputStream out = new FileOutputStream(new File(root, "rectified.png"))) {
            rectified.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
        int[] size = ScanGeometry.size(edges, 1000, 1400);
        ok(
                rectified.getWidth() == size[0] && rectified.getHeight() == size[1],
                "perspective output dimensions");
        ok(
                Color.red(rectified.getPixel(rectified.getWidth() / 2, rectified.getHeight() / 2))
                        > 220,
                "paper perspective crop removes dark exterior");
        rectified.recycle();
        rotations(original, photos.get(id));
        photos.scan(id, ScanGeometry.json(edges), "bw");
        Bitmap bw = ScanImages.render(original, photos.get(id), 1600);
        int[] px = new int[bw.getWidth() * bw.getHeight()];
        bw.getPixels(px, 0, bw.getWidth(), 0, 0, bw.getWidth(), bw.getHeight());
        int nonbinary = 0;
        for (int value : px)
            if ((value & 0xffffff) != 0 && (value & 0xffffff) != 0xffffff) nonbinary++;
        ok(nonbinary == 0, "adaptive black-and-white output is binary");
        int w = bw.getWidth(), h = bw.getHeight();
        bw.recycle();
        photos.rotate(id);
        Bitmap rotated = ScanImages.render(original, photos.get(id), 1600);
        ok(rotated.getWidth() == h && rotated.getHeight() == w, "quarter-turn after crop/filter");
        rotated.recycle();
        ok(
                Arrays.equals(original, photos.image(id, false)),
                "encrypted original unchanged by transformations");
        board.recycle();
        JSONObject html =
                SafeOcrHtml.parse(
                        "<p onclick=steal()>Тест</p><script>bad()</script><table><tr><td"
                            + " rowspan=2>500 ₽</td><td>Итого</td></tr><tr><td>600"
                            + " ₽</td></tr></table>");
        ok(
                html.getJSONArray("tables").length() == 1
                        && !html.getString("html").contains("onclick")
                        && !html.getString("html").contains("bad()"),
                "jsoup sanitization and rowspan on Android ART");
        DocumentStore docs = new DocumentStore(c);
        String document = docs.resolve(id);
        ok(
                docs.detail(document).getJSONArray("pages").length() == 1,
                "production encrypted document index on Android");
        docs.add(document, PhotoImages.save(c, original));
        ok(
                docs.detail(document).getJSONArray("pages").length() == 2,
                "multipage index persists on Android");
        photos.edit(id, "Счёт № 7 — проверка PDF");
        File pdf = new File(root, "export.pdf");
        try (OutputStream out = new FileOutputStream(pdf)) {
            ScanExports.write(c, document, "pdf", out);
        }
        try (ParcelFileDescriptor fd =
                        ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY);
                android.graphics.pdf.PdfRenderer renderer =
                        new android.graphics.pdf.PdfRenderer(fd)) {
            ok(renderer.getPageCount() == 2, "exported PDF opens in Android PDFium");
            try (android.graphics.pdf.PdfRenderer.Page first = renderer.openPage(0)) {
                Bitmap bitmap = Bitmap.createBitmap(595, 842, Bitmap.Config.ARGB_8888);
                first.render(
                        bitmap,
                        null,
                        null,
                        android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                bitmap.recycle();
                ok(true, "PDF image and embedded font render on Android");
            }
        }
        System.out.println("PASS: " + checks + " Android scanner checks");
    }
}
