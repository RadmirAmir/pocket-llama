package dev.pocketllama.photo;

import dev.pocketllama.voice.*;

import java.io.File;
import java.nio.*;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;

/** On-device test of the production Java frontends, decoders and Android ORT. */
public final class MobileInferenceTests {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void speech(File dir, SpeechModels.Asr asr, String language) throws Exception {
        byte[] bytes = Files.readAllBytes(new File(dir, language + ".pcm").toPath());
        ShortBuffer source = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        float[] pcm = new float[source.remaining()];
        for (int i = 0; i < pcm.length; i++) pcm[i] = source.get() / 32768f;
        long time = System.nanoTime(), end = 800;
        List<SpeechRecognizer.Word> words = asr.recognize(pcm, end);
        StringBuilder transcript = new StringBuilder();
        for (SpeechRecognizer.Word w : words) {
            check(
                    w.startMs >= end && w.endMs > w.startMs && w.endMs <= 800 + pcm.length / 16,
                    "word times");
            end = w.endMs;
            transcript.append(w.text).append(' ');
        }
        String text = transcript.toString();
        System.out.println(
                "GigaAM v4 "
                        + language
                        + " audio_ms="
                        + pcm.length / 16
                        + " inference_ms="
                        + (System.nanoTime() - time) / 1000000
                        + " "
                        + text);
        check(words.size() >= 4, "too few words");
        float[] window = java.util.Arrays.copyOf(pcm, pcm.length + 48000);
        java.util.Arrays.fill(window, pcm.length, window.length, Float.NaN);
        List<SpeechRecognizer.Word> prefix = asr.recognize(window, pcm.length, 800);
        check(words.size() == prefix.size(), "GigaAM shared window size");
        for (int i = 0; i < words.size(); i++) {
            SpeechRecognizer.Word a = words.get(i), b = prefix.get(i);
            check(
                    a.startMs == b.startMs && a.endMs == b.endMs && a.text.equals(b.text),
                    "GigaAM shared window text and timestamps");
        }
        java.util.Arrays.fill(window, 0, pcm.length, 0f);
        check(asr.recognize(window, pcm.length, 0).isEmpty(), "silence with stale tail");
        System.out.println("PASS GigaAM bounded PCM and exact word times " + language);
        if (language.equals("en"))
            check(text.toLowerCase(Locale.ROOT).contains("friends fell out"), "English sample");
        else check(text.toLowerCase(Locale.ROOT).contains("лукоморья дуб"), "Russian sample");
    }

    private static void synthesis(File dir, SpeechModels.Asr asr) throws Exception {
        for (String lang : new String[] {"ru", "en", "time", "order"}) {
            for (String voice : new String[] {"f", "m", "mine"}) {
                byte[] bytes =
                        Files.readAllBytes(new File(dir, lang + "-" + voice + ".s16").toPath());
                ShortBuffer input =
                        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
                float[] pcm = new float[input.remaining() * 2 / 3];
                for (int i = 0; i < pcm.length; i++) {
                    int p = i * 3 / 2;
                    pcm[i] =
                            (input.get(p) + input.get(Math.min(input.limit() - 1, p + i % 2)))
                                    / 65536f;
                }
                StringBuilder words = new StringBuilder();
                for (SpeechRecognizer.Word word : asr.recognize(pcm, 0))
                    words.append(word.text).append(' ');
                String text = words.toString().toLowerCase(Locale.ROOT);
                System.out.println("Pokka -> GigaAM " + lang + "/" + voice + " " + text);
                boolean matches;
                switch (lang) {
                    case "ru":
                        matches = text.contains("москв") || text.contains("погод");
                        break;
                    case "en":
                        matches = text.contains("weather") || text.contains("london");
                        break;
                    case "time":
                        matches =
                                text.matches(".*\\b0?9:05\\b.*")
                                        || text.contains("девять ноль пять");
                        break;
                    case "order":
                        matches =
                                text.matches(".*\\b0042\\b.*")
                                        || text.contains("zero zero four two");
                        break;
                    default:
                        throw new AssertionError(lang);
                }
                check(matches, "Pokka round trip " + voice + lang);
            }
        }
    }

    private static OcrRaster fixture(File dir, String name) throws Exception {
        byte[] luma = Files.readAllBytes(new File(dir, name).toPath());
        int[] pixels = new int[luma.length];
        for (int i = 0; i < pixels.length; i++)
            pixels[i] = 0xff000000 | ((luma[i] & 255) * 0x010101);
        return new OcrRaster(1120, 720, pixels);
    }

    private static void verifyForms(File dir, OcrEngine ocr) throws Exception {
        String[] expected = {
            "Москва 2026",
            "2010",
            "Pocket notes",
            "3120",
            "Привет мир",
            "4250",
            "Hello world",
            "5360",
            "Бюджет 12500",
            "6470",
            "Project 42",
            "7580"
        };
        for (int angle : new int[] {-6, 6}) {
            List<OcrEngine.Line> fields =
                    ocr.recognize(fixture(dir, "form" + angle + ".gray"), (d, t, p) -> {});
            check(fields.size() == expected.length, "missing form fields " + angle);
            for (int i = 0; i < expected.length; i++)
                check(expected[i].equals(fields.get(i).text), "wrong field " + i + " at " + angle);
            System.out.println(
                    "PASS OCR ordered bilingual form angle=" + angle + " fields=" + fields.size());
        }
    }

    private static void extraWideLine() {
        int w = 4096;
        int[] pixels = new int[w * 32];
        for (int i = 0; i < pixels.length; i++)
            pixels[i] = (i % w < w / 2) ? 0xff0000ff : 0xffff0000;
        OcrRaster page = new OcrRaster(w, 32, pixels);
        OcrGeometry.Box box =
                new OcrGeometry.Box(new double[] {0, 0, w - 1, 0, w - 1, 31, 0, 31}, w - 1, 31, 1);
        int stride = OcrEngine.width(box, true);
        check(stride == 3200, "bounded over-wide line");
        check(
                OcrEngine.batchSize(List.of(box, box), 0, stride, 2, true) == 1,
                "wide input memory budget");
        FloatBuffer input = FloatBuffer.allocate(3 * 48 * stride);
        page.recognizer(input, 0, box, stride, stride);
        int red = 2 * stride * 48;
        check(input.get(0) == 1 && input.get(red) == -1, "wide line left edge");
        check(
                input.get(stride - 1) == -1 && input.get(red + stride - 1) == 1,
                "wide line right edge");
        System.out.println("PASS OCR full source span at width limit");
    }

    private static OcrEngine.Line sample(String text) {
        return new OcrEngine.Line(text, 1, new double[8]);
    }

    private static void scripts() {
        check(
                !OcrEngine.preferCyrillic(List.of(sample("2026.06 A-12"), sample("ул."))),
                "digits and abbreviations");
        check(
                !OcrEngine.preferCyrillic(List.of(sample("Business receipt"), sample("ООО"))),
                "Latin header");
        check(OcrEngine.preferCyrillic(List.of(sample("ООО"))), "Cyrillic first line");
        check(
                OcrEngine.preferCyrillic(List.of(sample("ACME"), sample("Бюджет на 2026 год"))),
                "second script sample");
        OcrGeometry.Box b = new OcrGeometry.Box(new double[8], 120, 20, 1);
        check(
                OcrEngine.width(b, true) == 320 && OcrEngine.width(b, false) == 288,
                "short input bucket");
        check(
                OcrEngine.batchSize(List.of(b, b, b, b), 0, 320, 1, true) == 1,
                "no batch across script decision");
        check(
                OcrEngine.batchSize(List.of(b, b, b, b), 0, 320, 4, true) == 4,
                "bounded batch after decision");
    }

    private static void ocr(File dir) throws Exception {
        extraWideLine();
        scripts();
        OcrRaster image = fixture(dir, "page.gray");
        String first = null;
        for (OcrBatchPolicy.Mode mode : OcrBatchPolicy.Mode.values()) {
            try (OcrEngine ocr = new OcrEngine(dir, mode)) {
                for (int i = 0; i < 2; i++) {
                    int[] batches = {0, 0};
                    long[] detectionEnd = {0};
                    long started = System.nanoTime();
                    List<OcrEngine.Line> lines =
                            ocr.recognize(
                                    image,
                                    (done, total, partial) -> {
                                        if (done == 0) detectionEnd[0] = System.nanoTime();
                                        if (done > 0) {
                                            check(
                                                    done > batches[1] && done <= total,
                                                    "ordered progress");
                                            batches[0]++;
                                            batches[1] = done;
                                        }
                                    });
                    long end = System.nanoTime();
                    if (i == 0) {
                        int[] empty = new int[320 * 256];
                        java.util.Arrays.fill(empty, 0xffffffff);
                        check(
                                ocr.recognize(new OcrRaster(320, 256, empty), (d, t, p) -> {})
                                        .isEmpty(),
                                "prior output leaked into a smaller page");
                    }
                    StringBuilder text = new StringBuilder();
                    for (OcrEngine.Line line : lines) text.append(line.text).append(' ');
                    System.out.println(
                            "OCR mode="
                                    + mode
                                    + " page="
                                    + (i + 1)
                                    + " elapsed_ms="
                                    + (end - started) / 1000000
                                    + " recognition_ms="
                                    + (end - detectionEnd[0]) / 1000000
                                    + " batches="
                                    + batches[0]
                                    + " lines="
                                    + lines.size()
                                    + " "
                                    + text);
                    String normalized = text.toString().toLowerCase(Locale.ROOT);
                    check(
                            normalized.contains("москва")
                                    && normalized.contains("hello")
                                    && normalized.contains("12500")
                                    && lines.size() == 8,
                            "bilingual OCR");
                    check(normalized.indexOf("москва") < normalized.indexOf("hello"), "line order");
                    check(batches[1] == 8, "all rows committed");
                    if (mode == OcrBatchPolicy.Mode.SINGLE)
                        check(batches[0] == 8, "one run per line");
                    if (mode == OcrBatchPolicy.Mode.BATCH
                            || mode == OcrBatchPolicy.Mode.AUTO && i == 0)
                        check(batches[0] < 8, "short lines were batched");
                    if (first == null) first = normalized;
                    else check(first.equals(normalized), "session reuse changed the page");
                }
                if (mode == OcrBatchPolicy.Mode.AUTO) verifyForms(dir, ocr);
                int[] blank = new int[image.width * image.height];
                java.util.Arrays.fill(blank, 0xffffffff);
                check(
                        ocr.recognize(new OcrRaster(1120, 720, blank), (d, t, p) -> {}).isEmpty(),
                        "stale text on blank page");
                try {
                    ocr.recognize(
                            new OcrRaster(1120, 720, blank),
                            (d, t, p) -> {
                                check(d == 0 && t == 0, "blank progress");
                                Thread cancel = new Thread(ocr::cancel, "cancel-ocr");
                                cancel.start();
                                cancel.join(3000);
                                check(!cancel.isAlive(), "UI cancellation blocked by worker");
                            });
                    throw new AssertionError("cancelled page completed");
                } catch (InterruptedException expected) {
                }
                try {
                    ocr.recognize(image, (d, t, p) -> {});
                    throw new AssertionError("ignored cancellation");
                } catch (InterruptedException expected) {
                }
            }
        }
        try (OcrEngine english = new OcrEngine(dir, true)) {
            StringBuilder text = new StringBuilder();
            for (OcrEngine.Line line : english.recognize(image, (n, count, partial) -> {}))
                text.append(line.text).append(' ');
            String normalized = text.toString().toLowerCase(Locale.ROOT);
            check(
                    normalized.contains("hello")
                            && normalized.contains("project")
                            && normalized.contains("12500"),
                    "English reader with its own alphabet");
        }
        System.out.println("PASS OCR shape changes, cross-thread cancellation and repeated modes");
    }

    private static void embedding(File dir) throws Exception {
        float[] longWindow = new float[48000];
        java.util.Random random = new java.util.Random(0x5412);
        for (int i = 0; i < longWindow.length; i++)
            longWindow[i] = (random.nextFloat() - .5f) * .4f;
        float[] shortWindow = java.util.Arrays.copyOf(longWindow, 12800);
        try (SpeechModels.Speaker speaker = new SpeechModels.Speaker(dir, 1)) {
            float[] full = speaker.embed(longWindow);
            float[] partial = speaker.embed(shortWindow);
            check(full.length > 0 && full.length == partial.length, "CAM++ output dimensions");
            check(
                    java.util.Arrays.equals(partial, speaker.embed(longWindow, shortWindow.length)),
                    "CAM++ must ignore samples beyond the requested prefix");
            check(
                    Math.abs(SpeakerClusters.dot(partial, partial) - 1.0) < 1e-5,
                    "normalized CAM++ output");
            check(
                    java.util.Arrays.equals(full, speaker.embed(longWindow)),
                    "CAM++ stale frame after shorter window");
            System.out.println("PASS CAM++ embeddings across 3 s, 0.8 s and 3 s windows");
        }
    }

    public static void main(String[] args) {
        try {
            File dir = new File(args[0]);
            if ("speech".equals(args[1])) {
                VadParityTests.main(args);
                embedding(dir);
                try (SpeechModels.Asr asr = new SpeechModels.Asr(dir, 2)) {
                    speech(dir, asr, "en");
                    speech(dir, asr, "ru");
                    synthesis(dir, asr);
                    check(asr.recognize(new float[16000], 0).isEmpty(), "silence");
                }
            } else {
                ocr(dir);
            }
            System.out.println("PASS: bilingual " + args[1] + " on Android");
        } catch (Throwable failure) {
            failure.printStackTrace(System.out);
            System.exit(1);
        }
    }
}
