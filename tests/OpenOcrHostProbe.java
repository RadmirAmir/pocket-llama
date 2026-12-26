package dev.pocketllama.photo;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;

import javax.imageio.ImageIO;

/** Production Java ORT graphs and postprocessing, with a fresh synthetic bilingual page. */
public final class OpenOcrHostProbe {
    private static final String[] REFERENCE = {
        "Pocket Llama", "Проверка текста", "Invoice 12450", "Документ на телефоне"
    };

    private static OcrRaster fixture(File folder, int tilt, boolean blank) throws Exception {
        BufferedImage image = new BufferedImage(1400, 920, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        if (!blank) {
            g.rotate(Math.toRadians(tilt), 700, 460);
            g.setRenderingHint(
                    RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(Color.BLACK);
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 60));
            for (int i = 0; i < REFERENCE.length; i++)
                g.drawString(REFERENCE[i], 100, 158 + 170 * i);
        }
        g.dispose();
        if (tilt == 0 && !blank) ImageIO.write(image, "png", new File(folder, "bilingual.png"));
        return new OcrRaster(1400, 920, image.getRGB(0, 0, 1400, 920, null, 0, 1400));
    }

    public static void main(String[] args) throws Exception {
        File folder = new File(args[0]);
        OcrRaster bilingual = fixture(folder, 0, false);
        long first = System.nanoTime();
        try (OpenOcrEngine engine = new OpenOcrEngine(folder)) {
            for (int tilt : new int[] {0, -7, 360}) {
                boolean blank = tilt == 360;
                OcrRaster input = tilt == 0 ? bilingual : fixture(folder, tilt, blank);
                long start = tilt == 0 ? first : System.nanoTime();
                List<OcrEngine.Line> lines = engine.recognize(input, (n, total, partial) -> {});
                StringBuilder text = new StringBuilder();
                for (OcrEngine.Line line : lines) {
                    if (line.box.length != 8 || !(line.score >= .60f && line.score <= 1))
                        throw new AssertionError("Invalid line");
                    for (int i = 0; i < 8; i++)
                        if (!(line.box[i] >= 0
                                && line.box[i] < (i % 2 == 0 ? input.width : input.height)))
                            throw new AssertionError("Invalid box");
                    text.append(line.text).append(' ');
                }
                long millis = (System.nanoTime() - start) / 1000000;
                System.out.println(tilt + " degrees " + millis + " ms " + text);
                if (tilt == 0)
                    Files.writeString(
                            folder.toPath().resolve("openocr-result.txt"),
                            millis + "\n" + String.join(" ", REFERENCE) + "\n" + text);
                String result = text.toString().toLowerCase(Locale.ROOT).replace(" ", "");
                if (blank
                        ? !result.isEmpty()
                        : !(result.contains("pocket")
                                && result.contains("12450")
                                && result.contains("текста")
                                && result.contains("телефоне"))) throw new AssertionError(result);
            }
            engine.cancel();
            try {
                engine.recognize(fixture(folder, 0, true), (n, total, partial) -> {});
                throw new AssertionError("Cancelled request started");
            } catch (InterruptedException expected) {
            }
        }
    }
}
