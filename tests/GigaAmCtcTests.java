package dev.pocketllama.voice;

import java.io.*;
import java.nio.FloatBuffer;
import java.nio.file.*;
import java.util.List;

public final class GigaAmCtcTests {
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }

    private static GigaAmCtc parse(String text) throws IOException {
        return new GigaAmCtc(new BufferedReader(new StringReader(text)));
    }

    public static void main(String[] args) throws Exception {
        String tokens = Files.readString(Path.of(args[0]));
        GigaAmCtc decoder = parse(tokens);
        // Repeated emissions, blank separating the two с, two spaces, punctuation,
        // a second alphabet, Ё and a spurious last frame beyond encoded_lengths.
        int[] labels = {0, 88, 88, 110, 127, 145, 127, 110, 7, 0, 0, 39, 64, 64, 9, 0, 77, 142, 1, 2};
        FloatBuffer values = FloatBuffer.allocate(labels.length * GigaAmCtc.CLASSES);
        for (int i = 0; i < labels.length; i++) values.put(i * GigaAmCtc.CLASSES + labels[i], 1f);
        List<SpeechRecognizer.Word> words = decoder.decode(values, labels.length, 19, 30400, 2000);
        check(words.size() == 3);
        check(words.get(0).text.equals("Касса,") && words.get(0).startMs == 2100 && words.get(0).endMs == 2900);
        check(words.get(1).text.equals("Po.") && words.get(1).startMs == 3100);
        check(words.get(2).text.equals("Ёё!") && words.get(2).endMs == 3900);
        check(decoder.decode(values, labels.length, 0, 16000, 0).isEmpty());
        check(values.position() == 0);
        for (String invalid : new String[]{tokens.replace("<blk> 145", "x 145"),
                tokens.replace("▁ 0", "▁ 1"), tokens + "y 146\n", ""}) {
            try { parse(invalid); throw new AssertionError(); } catch (IOException expected) {}
        }
        try { decoder.decode(values, labels.length, 21, 16000, 0); throw new AssertionError(); }
        catch (IOException expected) {}
        System.out.println("PASS: GigaAM v4 vocabulary, RU/EN, blank, repeat, padding, absolute word timestamps");
    }
}
