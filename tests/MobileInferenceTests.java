import android.graphics.*;
import dev.pocketllama.voice.*;
import dev.pocketllama.photo.*;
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
            check(w.startMs >= end && w.endMs > w.startMs && w.endMs <= 800 + pcm.length / 16, "word times");
            end = w.endMs;
            transcript.append(w.text).append(' ');
        }
        String text = transcript.toString();
        System.out.println("GigaAM v4 " + language + " audio_ms=" + pcm.length / 16 +
                " inference_ms=" + (System.nanoTime() - time) / 1000000 + " " + text);
        check(words.size() >= 4, "too few words");
        if (language.equals("en")) check(text.toLowerCase(Locale.ROOT).contains("friends fell out"), "English sample");
        else check(text.toLowerCase(Locale.ROOT).contains("лукоморья дуб"), "Russian sample");
    }

    private static void ocr(File dir) throws Exception {
        Bitmap bitmap = Bitmap.createBitmap(1120, 720, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextSize(44);
        String[] rows = {"Москва 2026", "Pocket notes", "Привет мир", "Hello world",
                "Бюджет 12500", "Project 42", "Русский текст", "English text"};
        for (int i = 0; i < rows.length; i++) canvas.drawText(rows[i], 64, 75 + 80 * i, paint);
        int[] pixels = new int[1120 * 720];
        bitmap.getPixels(pixels, 0, 1120, 0, 0, 1120, 720);
        bitmap.recycle();
        OcrRaster image = new OcrRaster(1120, 720, pixels);
        OcrEngine ocr = new OcrEngine(dir);
        for (int i = 0; i < 2; i++) {
            long started = System.nanoTime();
            List<OcrEngine.Line> lines = ocr.recognize(image, (done, total, partial) -> {});
            StringBuilder text = new StringBuilder();
            for (OcrEngine.Line line : lines) text.append(line.text).append(' ');
            System.out.println("OCR elapsed_ms=" + (System.nanoTime()-started)/1000000 + " " + text);
            String normalized = text.toString().toLowerCase(Locale.ROOT);
            check(normalized.contains("москва") && normalized.contains("hello") &&
                    normalized.contains("12500") && lines.size() == rows.length, "bilingual OCR");
        }
    }

    public static void main(String[] args) {
        try {
            File dir = new File(args[0]);
            if ("speech".equals(args[1])) {
                try (SpeechModels.Asr asr = new SpeechModels.Asr(dir, 2)) {
                    speech(dir, asr, "en");
                    speech(dir, asr, "ru");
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
