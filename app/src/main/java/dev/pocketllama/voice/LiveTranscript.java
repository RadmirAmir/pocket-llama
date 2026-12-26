package dev.pocketllama.voice;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** One recording, one 16 kHz timeline. Times are independent of the worker's wall clock. */
final class LiveTranscript implements AutoCloseable {
    static final int PACKET = 5120; // 320 ms; 4 FASTDIAR frames and 10 Silero windows
    private final GigaAmStream asr;
    private final FastDiarStream speakers;
    private final float[] audio = new float[PACKET];
    private final StringBuilder recent = new StringBuilder();
    private int lastSpeaker;
    private long samples;
    private boolean finished;

    interface Sink {
        void add(SpeechRecognizer.Word word, int speaker) throws Exception;
    }

    LiveTranscript(File models, File vad) throws Exception {
        asr = new GigaAmStream(models);
        try {
            speakers = vad == null ? null : new FastDiarStream(models, vad);
        } catch (Exception | Error failure) {
            asr.close();
            throw failure;
        }
    }

    /** Every nonfinal packet must be full. The last packet may be empty or short. */
    String accept(short[] pcm, boolean last, Sink sink) throws Exception {
        if (finished || pcm.length > PACKET || !last && pcm.length != PACKET)
            throw new IllegalStateException("Invalid live packet");
        finished = last;
        samples += pcm.length;
        try {
            for (int i = 0; i < pcm.length; i++) audio[i] = pcm[i] / 32768f;
            if (pcm.length != 0) {
                if (speakers != null) speakers.push(audio, pcm.length);
                asr.push(audio, pcm.length);
            }
            if (last) {
                asr.finish();
                if (speakers != null) speakers.finish();
            }
            Deque<SpeechRecognizer.Word> words = asr.pending();
            while (!words.isEmpty()) {
                SpeechRecognizer.Word word = words.peek();
                long midpoint = (word.startMs + word.endMs) / 2;
                if (!last && speakers != null && midpoint >= speakers.decidedMs()) break;
                int speaker = speakers == null ? 0 : speakers.at(midpoint);
                long end = Math.min(word.endMs, samples / 16);
                if (end <= word.startMs) throw new IOException("Invalid live transcript time");
                sink.add(new SpeechRecognizer.Word(word.text, word.startMs, end), speaker);
                words.remove();
                if (speaker != lastSpeaker) {
                    if (recent.length() > 0) recent.append('\n');
                    if (speaker > 0) recent.append('#').append(speaker).append(" ·");
                    lastSpeaker = speaker;
                }
                recent.append(' ').append(word.text);
                trim(recent);
            }
            StringBuilder preview = new StringBuilder(recent);
            for (SpeechRecognizer.Word w : words) preview.append(' ').append(w.text);
            if (!asr.partial().isEmpty()) preview.append(' ').append(asr.partial());
            trim(preview);
            return preview.toString().trim();
        } finally {
            Arrays.fill(audio, 0);
        }
    }

    private static void trim(StringBuilder s) {
        if (s.length() > 116) {
            int index = s.indexOf(" ", s.length() - 116);
            s.delete(0, index >= 0 ? index : s.length() - 116);
        }
    }

    long samples() {
        return samples;
    }

    @Override
    public void close() throws Exception {
        try {
            asr.close();
        } finally {
            if (speakers != null) speakers.close();
        }
    }
}
