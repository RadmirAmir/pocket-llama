package dev.pocketllama.photo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;

import javax.imageio.ImageIO;

/**
 * Input decoding is outside the timer. Use the production engine, including its geometry and CTC.
 */
public final class PageOcrProbe {
    private static final PrintWriter REPORT =
            new PrintWriter(System.out, true, StandardCharsets.UTF_8);

    private static void page(OcrEngine engine, File file, boolean cold) throws Exception {
        BufferedImage bitmap = ImageIO.read(file);
        int w = bitmap.getWidth(), h = bitmap.getHeight();
        OcrRaster image = new OcrRaster(w, h, bitmap.getRGB(0, 0, w, h, null, 0, w));
        long[] detected = {0};
        long start = System.nanoTime();
        List<OcrEngine.Line> lines;
        boolean rejected = false;
        try {
            lines =
                    engine.recognize(
                            image,
                            (done, total, output) -> {
                                if (done == 0) detected[0] = System.nanoTime();
                            });
        } catch (IOException error) {
            // The original engine rejects the whole page on a single over-wide line.
            // Score that as empty instead of excluding the hard image from the denominator.
            if (!"Слишком длинная строка. Снимите участок крупнее".equals(error.getMessage()))
                throw error;
            lines = List.of();
            rejected = true;
        }
        long end = System.nanoTime();
        System.err.println(
                "page "
                        + file.getName()
                        + " rejected="
                        + rejected
                        + " ms="
                        + (end - start) / 1000000);
        JSONArray text = new JSONArray();
        for (OcrEngine.Line line : lines) text.put(line.text);
        REPORT.println(
                new JSONObject()
                        .put("case", file.getName())
                        .put("cold", cold)
                        .put("rejected", rejected)
                        .put("ms", (end - start) / 1e6)
                        .put("detectionMs", (detected[0] - start) / 1e6)
                        .put("lines", text));
    }

    public static void main(String[] args) throws Exception {
        boolean english = args[0].equals("--english");
        int start = english ? 1 : 0;
        File models = new File(args[start]);
        // Older reference checkouts have only the single-argument constructor.
        try (OcrEngine engine =
                english
                        ? OcrEngine.class
                                .getConstructor(File.class, boolean.class)
                                .newInstance(models, true)
                        : new OcrEngine(models)) {
            page(engine, new File(args[start + 1]), true);
            for (int i = start + 1; i < args.length; i++) page(engine, new File(args[i]), false);
        }
    }
}
