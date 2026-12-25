import dev.pocketllama.voice.PcmFile;

import java.io.*;
import java.util.*;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

public final class PcmBench {
    private static final SecretKey TEST = new SecretKeySpec(new byte[32], "AES");
    private static final int SECONDS = 900;
    private static final short[] segment = new short[16000];

    static {
        Random rng = new Random(57423);
        for (int i = 0; i < segment.length; i++) segment[i] = (short) (rng.nextInt() >>> 16);
    }

    static void create(File file) throws Exception {
        try (PcmFile audio = new PcmFile(file, true, TEST)) {
            for (int i = 0; i < SECONDS; i++) {
                audio.append(segment, segment.length);
                if (i % 2 == 0) audio.checkpoint();
            }
        }
    }

    static long read(File file) throws Exception {
        long sum = 1;
        try (PcmFile audio = new PcmFile(file, false, TEST)) {
            float[] reusable = new float[512];
            for (int i = 0; i < 2048; i++) {
                long pos = (long) i * 512;
                float[] values = PcmProbe.read(audio, pos, reusable);
                if (values.length != 512
                        || values[23] != segment[(int) ((pos + 23) % segment.length)] / 32768f)
                    throw new AssertionError();
                sum = sum * 31 + Arrays.hashCode(values);
            }
        }
        return sum;
    }

    public static void main(String[] args) throws Exception {
        File file = new File(args[0]);
        if (!file.exists()) create(file);
        Bench.measure(
                "pcm-index-15min",
                5,
                17,
                2,
                () -> {
                    try (PcmFile audio = new PcmFile(file, false, TEST)) {
                        if (audio.samples() != 16000L * SECONDS) throw new AssertionError("length");
                        return audio.samples();
                    }
                });
        Bench.measure("pcm-read-2048-frames", 7, 17, 1, () -> read(file));
        Bench.measure(
                "pcm-read-3x12s",
                5,
                15,
                1,
                () -> {
                    try (PcmFile audio = new PcmFile(file, false, TEST)) {
                        long sum = 0;
                        for (int i = 0; i < 3; i++)
                            sum =
                                    sum * 31
                                            + Arrays.hashCode(
                                                    audio.read(27540 + i * 179200, 192000));
                        return sum;
                    }
                });
    }
}
