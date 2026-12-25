import dev.pocketllama.voice.SincResampler;

import java.util.*;

public final class ResampleBench {
    static long convert(int rate, float[] input) throws Exception {
        long[] count = {0};
        SincResampler sink =
                new SincResampler(rate, x -> count[0] = 31 * count[0] + Float.floatToRawIntBits(x));
        for (float f : input) sink.accept(f);
        sink.finish();
        return count[0];
    }

    public static void main(String[] args) throws Exception {
        Random rng = new Random(98272351);
        for (int rate : new int[] {16000, 48000, 44100, 8000, 96000}) {
            float[] audio = new float[rate * 2 + 19];
            for (int i = 0; i < audio.length; i++) audio[i] = rng.nextFloat() - .5f;
            Bench.measure("resample-" + rate, 5, 17, 4, () -> convert(rate, audio));
        }
    }
}
