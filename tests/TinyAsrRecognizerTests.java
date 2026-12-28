package dev.pocketllama.voice;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Actual child pipes, a two-window exchange, malformed replies and blocked workers. */
public final class TinyAsrRecognizerTests {
    private static int checks;

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
        checks++;
    }

    private static TinyAsrRecognizer fixture(String mode, long timeoutMs) {
        ProcessBuilder child = new ProcessBuilder(
                new File(System.getProperty("java.home"), "bin/java").getAbsolutePath(),
                "-XX:-UsePerfData", "-cp", System.getProperty("java.class.path"),
                TinyAsrRecognizerTests.class.getName(), mode);
        return new TinyAsrRecognizer(child, timeoutMs);
    }

    private static void child(String mode) throws Exception {
        System.err.println("PRIVATE_DIAGNOSTICS");
        if (mode.equals("no-ready")) return;
        if (mode.equals("slow-start")) Thread.sleep(20000);
        System.out.write("READY\n".getBytes(StandardCharsets.US_ASCII));
        System.out.flush();
        if (mode.equals("blocked")) Thread.sleep(20000);
        try (DataInputStream input = new DataInputStream(System.in)) {
            for (int turn = 1; ; turn++) {
                int count;
                try {
                    count = Integer.reverseBytes(input.readInt());
                } catch (EOFException done) {
                    return;
                }
                if (count != 16000) throw new AssertionError("wrong PCM prefix");
                for (int i = 0; i < count; i++) {
                    int expect = i == 0 ? -32768 : i == 1 ? 32767 : i == 2 ? 16384 : 0;
                    if (Short.reverseBytes(input.readShort()) != expect)
                        throw new AssertionError("wrong sample");
                }
                if (mode.equals("short")) return;
                if (mode.equals("no-reply")) Thread.sleep(20000);
                if (mode.equals("oversize")) {
                    System.out.write(new byte[300000]);
                    return;
                }
                String json = "[{\"text\":\"問" + turn + "\",\"start\":0.1,\"end\":0.32},"
                        + "{\"text\":\"好\",\"start\":0.4,\"end\":0.6,\"join\":true}]\n";
                System.out.write(json.getBytes(StandardCharsets.UTF_8));
                System.out.flush();
            }
        }
    }

    private static void invalid(String json) throws Exception {
        try {
            TinyAsrRecognizer.words(json, 16000, 0);
            throw new AssertionError("malformed word accepted");
        } catch (IOException expected) {
            check(!expected.getMessage().contains("PRIVATE"), "model output stays private");
        }
    }

    private static void cancel() throws Exception {
        TinyAsrRecognizer recognizer = fixture("blocked", 15000);
        FutureTask<Void> job = new FutureTask<>(() -> {
            try (TinyAsrRecognizer r = recognizer) {
                r.recognize(new float[480000], 0);
                return null;
            }
        });
        Thread owner = new Thread(job);
        owner.start();
        Thread.sleep(300);
        recognizer.cancel();
        try {
            job.get(5, TimeUnit.SECONDS);
            throw new AssertionError("missing cancellation");
        } catch (ExecutionException stopped) {
            check(stopped.getCause() instanceof InterruptedException, "cancel blocked pipe");
        } finally {
            owner.join(5000);
        }
        recognizer.cancel();
        recognizer.close();
        check(!owner.isAlive(), "worker released");
    }

    // Optional integration call: executable, unpacked model, VAD, language code, 16 kHz S16LE.
    private static void probe(String[] args) throws Exception {
        float[] audio = new float[255360];
        int n = 0;
        try (DataInputStream stream = new DataInputStream(
                new BufferedInputStream(new FileInputStream(args[4])))) {
            while (n < audio.length) {
                int lo = stream.read();
                if (lo < 0) break;
                audio[n++] = (short) (lo | (stream.readUnsignedByte() << 8)) / 32768f;
            }
        }
        try (TinyAsrRecognizer r = new TinyAsrRecognizer(
                new File(args[0]), new File(args[1]), new File(args[2]), args[3])) {
            List<SpeechRecognizer.Word> first = r.recognize(audio, n, 0);
            List<SpeechRecognizer.Word> next = r.recognize(audio, n, 25000);
            check(!first.isEmpty() && first.size() == next.size(), "two real windows");
            int joins = 0;
            for (int i = 0; i < first.size(); i++) {
                SpeechRecognizer.Word a = first.get(i), b = next.get(i);
                check(a.text.equals(b.text) && a.joinPrevious == b.joinPrevious
                        && b.startMs == a.startMs + 25000 && b.endMs == a.endMs + 25000,
                        "per-window reset and absolute times");
                if (a.joinPrevious) joins++;
            }
            System.out.println(args[3] + " words=" + first.size() + " joined=" + joins
                    + " limitMs=" + n / 16 + " repeated timestamps OK");
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 5) {
            probe(args);
            return;
        }
        if (args.length == 1) {
            child(args[0]);
            return;
        }
        float[] data = new float[16002];
        data[0] = -1;
        data[1] = 1;
        data[2] = .5f;
        data[16000] = Float.NaN;
        try (TinyAsrRecognizer recognizer = fixture("ok", 10000)) {
            for (int i = 1; i <= 2; i++) {
                long offset = i * 12345L;
                List<SpeechRecognizer.Word> words = recognizer.recognize(data, 16000, offset);
                check(words.size() == 2 && words.get(0).text.equals("問" + i)
                        && words.get(1).text.equals("好"), "UTF-8, reused process");
                check(!words.get(0).joinPrevious && words.get(1).joinPrevious, "join flag");
                check(words.get(0).startMs == offset + 100 && words.get(1).endMs == offset + 600,
                        "absolute word times");
            }
        }
        check(TinyAsrRecognizer.words("[]", 16000, 0).isEmpty(), "empty VAD window");
        for (String sample : List.of("Привет", "مرحبا", "नमस्ते", "こんにちは", "Olá", "👋")) {
            String raw = "[{\"start\":0.9,\"end\":1.01,\"text\":\"" + sample + "\"}]";
            SpeechRecognizer.Word w = TinyAsrRecognizer.words(raw, 16000, 500).get(0);
            check(w.text.equals(sample) && w.endMs == 1500, "Unicode and frame padding");
        }
        for (String raw : List.of("[] []", "{}", "[PRIVATE", "[{}]",
                "[{\"start\":-1,\"end\":0,\"text\":\"PRIVATE\"}]",
                "[{\"start\":0.8,\"end\":0.1,\"text\":\"PRIVATE\"}]",
                "[{\"start\":0,\"end\":4,\"text\":\"PRIVATE\"}]",
                "[{\"start\":0,\"end\":1,\"join\":1,\"text\":\"PRIVATE\"}]"))
            invalid(raw);
        for (String mode : List.of("no-ready", "short", "oversize", "slow-start", "no-reply")) {
            boolean timeout = mode.equals("slow-start") || mode.equals("no-reply");
            try (TinyAsrRecognizer recognizer = fixture(mode, timeout ? 900 : 10000)) {
                recognizer.recognize(data, 16000, 0);
                throw new AssertionError("missed error " + mode);
            } catch (IOException expected) {
                check(!expected.getMessage().contains("PRIVATE"), "stderr stays private");
                if (timeout) check(expected.getMessage().contains("вовремя"), "deadline");
            }
        }
        cancel();
        System.out.println("TinyASR process checks passed: " + checks);
    }
}
