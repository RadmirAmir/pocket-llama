import dev.pocketllama.voice.PcmFile;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.Random;

import javax.crypto.spec.SecretKeySpec;

/** Compiled and run separately against two source trees. Test-only generated data and key. */
public final class MediaCompatibilityTests {
    public static void main(String[] args) throws Exception {
        File target = new File(args[1]);
        SecretKeySpec synthetic = new SecretKeySpec(new byte[32], "AES");
        Random rng = new Random(11492816);
        short[] samples = new short[1750913];
        for (int i = 0; i < samples.length; i++) samples[i] = (short) rng.nextInt();
        if ("write".equals(args[0])) {
            if (target.exists()) throw new AssertionError("Synthetic test file already exists");
            try (PcmFile f = new PcmFile(target, true, synthetic)) {
                int written = 0;
                while (written < samples.length) {
                    int end = Math.min(samples.length, written + 1 + rng.nextInt(70000));
                    f.append(java.util.Arrays.copyOfRange(samples, written, end), end - written);
                    if (rng.nextBoolean()) f.checkpoint();
                    written = end;
                }
            }
            return;
        }
        if (!"verify".equals(args[0]) || !target.isFile()) throw new IllegalArgumentException();
        long bytes = target.length();
        try (RandomAccessFile log = new RandomAccessFile(target, "rw")) {
            log.seek(bytes);
            log.writeInt(128);
            log.write(new byte[25]);
        }
        try (PcmFile f = new PcmFile(target, false, synthetic)) {
            if (f.samples() != samples.length) throw new AssertionError("Samples");
            int start = 0;
            while (start < samples.length) {
                float[] chunk = f.read(start, 179201);
                if (chunk.length != Math.min(samples.length - start, 179201))
                    throw new AssertionError("Short read");
                for (int j = 0; j < chunk.length; j++)
                    if (chunk[j] != samples[start + j] / 32768f)
                        throw new AssertionError("Sequential offset " + (start + j));
                start += chunk.length;
            }
            for (int i = 0; i < 240; i++) {
                int pos = rng.nextInt(samples.length);
                float[] chunk = f.read(pos, 512);
                if (chunk.length != Math.min(samples.length - pos, 512))
                    throw new AssertionError("Tail");
                for (int j = 0; j < chunk.length; j++)
                    if (chunk[j] != samples[pos + j] / 32768f)
                        throw new AssertionError("Seek offset " + (pos + j));
            }
        }
        if (target.length() != bytes + 29) throw new AssertionError("Read-only open altered file");
        if (PcmFile.repair(target, synthetic) != samples.length || target.length() != bytes)
            throw new AssertionError("Recover interrupted write");
        System.out.println(
                "PASS "
                        + target.getName()
                        + " v1 file, "
                        + samples.length
                        + " exact samples, 240 seeks and tail recovery");
    }
}
