import dev.pocketllama.voice.*;

import java.io.*;
import java.util.*;

public class SpeechBench {
    static float[] fixture(int length) {
        Random rng = new Random(71904);
        float[] data = new float[length];
        for (int i = 0; i < length; i++)
            if (i % 11033 > 900) data[i] = ((rng.nextInt() >>> 16) - 32768) / 131072f;
        return data;
    }

    static long hash(float[] data) {
        return Arrays.hashCode(data);
    }

    public static void main(String[] args) throws Exception {
        File folder = new File(args[0]);
        float[] audio = fixture(12 * 16000), speaker = fixture(25600), frame = fixture(512);
        for (int i = 0; i < frame.length; i++) frame[i] = audio[i + 2048];
        SignalFeatures asr = new SignalFeatures(false), audioId = new SignalFeatures(true);

        try (SpeechModels.Vad vad = new SpeechModels.Vad(folder)) {
            int[] seq = {
                512, 512, 511, 449, 384, 2, 0, 512, 47, 512, 512, 31, 512, 512, 511, 512, 512, 512,
                512, 512, 512, 512, 512, 512
            };
            int[] index = {0};
            Bench.measure(
                    "silero-step",
                    8,
                    31,
                    96,
                    () -> {
                        int k = index[0]++;
                        int count = seq[k % seq.length];
                        frame[90] = audio[(k * 17) % audio.length];
                        return Float.floatToRawIntBits(vad.probability(frame, count));
                    });
        }
        Bench.measure("gigaam-input-12s", 8, 17, 2, () -> FeatureProbe.read(asr, audio).hashCode());
        Bench.measure(
                "campplus-input-1.6s",
                8,
                21,
                4,
                () -> FeatureProbe.read(audioId, speaker).hashCode());
        Bench.measure(
                "gigaam-frontend-init", 5, 17, 2, () -> new SignalFeatures(false).frames(8534));
        long checksum = 0;
        for (int n :
                new int[] {
                    0, 1, 63, 198, 319, 320, 398, 399, 400, 478, 479, 480, 481, 1023, 3369, 14000,
                    38807, 51199, 192000
                }) {
            float[] a = Arrays.copyOf(audio, n);
            checksum = checksum * 31 + hash(asr.extract(a));
            checksum = checksum * 31 + hash(audioId.extract(a));
        }
        System.out.println("feature cases 38 " + Long.toHexString(checksum));
        try (SpeechModels.Speaker embedder = new SpeechModels.Speaker(folder, 1)) {
            long embeds = 0;
            for (int n : new int[] {48000, 12800, 25600, 47350, 48000})
                embeds = embeds * 31 + hash(embedder.embed(Arrays.copyOf(audio, n)));
            System.out.println("CAM++ vector cases 5 " + Long.toHexString(embeds));
        }
        try (SpeechModels.Asr runner = new SpeechModels.Asr(folder, 1)) {
            long count = 0;
            for (int n : new int[] {28800, 13200, 43200})
                count += runner.recognize(Arrays.copyOf(audio, n), 800).size();
            System.out.println("GigaAM 3 real model windows " + count);
        }
    }
}
