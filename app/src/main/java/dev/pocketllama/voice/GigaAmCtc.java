package dev.pocketllama.voice;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;

/** Greedy character CTC for the pinned bilingual v4 E2E head. */
final class GigaAmCtc {
    static final int BLANK = 145;
    static final int CLASSES = BLANK + 1;
    private final char[] alphabet = new char[BLANK];

    GigaAmCtc(BufferedReader reader) throws IOException {
        for (int id = 0; id < CLASSES; id++) {
            String line = reader.readLine();
            String suffix = " " + id;
            if (line == null || !line.endsWith(suffix)) throw vocabularyError();
            String token = line.substring(0, line.length() - suffix.length());
            if (id == BLANK) {
                if (!"<blk>".equals(token)) throw vocabularyError();
            } else {
                if (token.length() != 1) throw vocabularyError();
                alphabet[id] = token.charAt(0);
            }
        }
        if (alphabet[0] != '▁' || reader.readLine() != null) throw vocabularyError();
    }

    private static IOException vocabularyError() {
        return new IOException("Invalid GigaAM v4 CTC vocabulary");
    }

    List<SpeechRecognizer.Word> decode(FloatBuffer probabilities, int frames, int valid,
                                       int samples, long offsetMs) throws IOException {
        if (frames < 1 || valid < 0 || valid > frames || samples < 320 ||
                probabilities.remaining() != (long) frames * CLASSES) {
            throw new IOException("Invalid GigaAM v4 CTC output");
        }
        List<SpeechRecognizer.Word> words = new ArrayList<>();
        if (valid == 0) return words;
        double msPerFrame = (samples / 16.0) / valid;
        int previous = BLANK;
        long start = 0, end = 0;
        StringBuilder word = new StringBuilder();
        for (int t = 0; t < valid; t++) {
            int base = probabilities.position() + t * CLASSES;
            int best = 0;
            float score = probabilities.get(base);
            for (int j = 1; j < CLASSES; j++) {
                float value = probabilities.get(base + j);
                if (value > score) { score = value; best = j; }
            }
            if (!Float.isFinite(score)) throw new IOException("Invalid GigaAM v4 score");
            int last = previous;
            previous = best; // A blank separates identical letters, as in «касса».
            if (best == BLANK || best == last) continue;
            char c = alphabet[best];
            if (c == '▁') {
                if (word.length() != 0) {
                    words.add(new SpeechRecognizer.Word(word.toString(), start, end));
                    word.setLength(0);
                }
            } else {
                if (word.length() == 0) start = offsetMs + Math.round(t * msPerFrame);
                end = offsetMs + Math.min(samples / 16, Math.round((t + 1) * msPerFrame));
                word.append(c);
            }
        }
        if (word.length() > 0) words.add(new SpeechRecognizer.Word(word.toString(), start, end));
        return words;
    }
}
