package dev.pocketllama.voice;

import java.io.File;
import java.io.PrintWriter;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Read only generated 24 kHz test clips, exactly as in the Android TTS integration check. */
public final class SpokenProbe {

    private static float[] pcm(Path path) throws Exception {
        byte[] bytes = Files.readAllBytes(path);
        ShortBuffer input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        float[] pcm = new float[input.remaining() * 2 / 3];
        for (int j = 0; j < pcm.length; j++) {
            int p = j * 3 / 2;
            pcm[j] = (input.get(p) + input.get(Math.min(input.limit() - 1, p + j % 2))) / 65536f;
        }

        return pcm;
    }

    public static void main(String[] args) throws Exception {
        PrintWriter report = new PrintWriter(System.out, true, StandardCharsets.UTF_8);
        File models = new File(args[0]);
        try (SpeechModels.Asr asr = new SpeechModels.Asr(models, 2)) {
            for (int i = 2; i < args.length; i++) {
                StringBuilder line = new StringBuilder();
                for (SpeechRecognizer.Word word : asr.recognize(pcm(Path.of(args[i])), 0))
                    line.append(word.text).append(' ');
                report.println("TEXT " + (i - 2) + " " + line.toString().trim());
            }
        }
        if (args[1].equals("-")) return;
        // Compare only to the two known synthetic controls. No vectors leave this JVM.
        try (SpeechModels.Speaker speaker = new SpeechModels.Speaker(models, 2)) {
            float[] f = speaker.embed(pcm(Path.of(args[1], "f-00.s16")));
            float[] m = speaker.embed(pcm(Path.of(args[1], "m-00.s16")));
            for (int i = 2; i < args.length; i++) {
                float[] v = speaker.embed(pcm(Path.of(args[i])));
                report.println(
                        "PAIR "
                                + (i - 2)
                                + " "
                                + SpeakerClusters.dot(f, v)
                                + " "
                                + SpeakerClusters.dot(m, v));
            }
        }
    }
}
