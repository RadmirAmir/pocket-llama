import dev.pocketllama.voice.SignalFeatures;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

/** Synthetic frontend reference for validate-frontend.py. See MobileInferenceTests for real ONNX. */
public final class VoiceHostProbe {
    private static void write(String name, float[] values) throws IOException {
        ByteBuffer out = ByteBuffer.allocate(values.length * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        out.asFloatBuffer().put(values);
        Files.write(Path.of(name), out.array());
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 2 || !args[0].equals("features")) {
            throw new IllegalArgumentException("Usage: VoiceHostProbe features PREFIX");
        }
        float[] signal = new float[16000];
        for (int i = 0; i < signal.length; i++) {
            signal[i] =
                    (float) (0.2 * Math.sin(i * 0.31)
                            + 0.1 * Math.cos(i * 1.11)
                            + 0.03 * Math.sin(i * i * 0.00013));
        }
        write(args[1] + "-input.f32", signal);
        write(args[1] + "-asr.f32", new SignalFeatures(false).extract(signal));
        write(args[1] + "-speaker.f32", new SignalFeatures(true).extract(signal));
    }
}
